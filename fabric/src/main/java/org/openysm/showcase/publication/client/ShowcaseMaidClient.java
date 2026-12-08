package org.openysm.showcase.publication.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.model.BundledModels;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.openysm.showcase.publication.LookProtocol.*;

/** Entity-targeted selections and live tracked references, owned by a Showcase client session. */
public final class ShowcaseMaidClient {
    private static final int MAX_REFERENCES = 1024;
    private static final long VIEW_GRACE = 40;
    private static final long ASSEMBLY_GRACE = 100;
    private static final long REQUEST_TIMEOUT = 1400;

    public record RenderLook(String model, String texture, ModelAssembly assembly) {}

    private final ShowcaseClientTransfers transfers;
    private final ShowcaseClientTransfers.Connection connection;
    private final Minecraft client;
    private final Supplier<Policy> policy;
    private final MaidLocalLooks local;
    private final Map<UUID, Ref> looks = new HashMap<>();
    private long requestId;
    private Pending pending;
    private String status = "";

    ShowcaseMaidClient(ShowcaseClientTransfers transfers, ShowcaseClientTransfers.Connection connection,
                       Minecraft client, Supplier<Policy> policy, String address, UUID account) {
        this.transfers = transfers;
        this.connection = connection;
        this.client = client;
        this.policy = policy;
        var integrated = client.getSingleplayerServer();
        String scope = integrated == null ? address
                : "world:" + integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        local = new MaidLocalLooks(scope, account);
    }

    public static boolean canEdit(TamableAnimal maid) {
        var session = ShowcaseClient.maids();
        return session != null && session.editable(maid);
    }

    /** Called from a native, open maid container while the actor can edit that maid. */
    public static @Nullable Target bind(TamableAnimal maid) {
        var session = ShowcaseClient.maids();
        return session != null && session.editable(maid) ? new Target(session, maid) : null;
    }

    /** The picker owns a session-bound UUID, not a reference to an entity that can unload. */
    public static final class Target {
        private final ShowcaseMaidClient session;
        private final ClientLevel level;
        private final UUID uuid;
        private final String name;
        private int entityId;
        private long nextLookup;
        private boolean lastSeenOwned;

        private Target(ShowcaseMaidClient session, TamableAnimal maid) {
            this.session = session;
            this.level = (ClientLevel) maid.level();
            this.uuid = maid.getUUID();
            this.name = maid.getDisplayName().getString();
            seen(maid);
        }

        public String name() { return name; }

        public boolean active() {
            return ShowcaseClient.maids() == session && session.client.player != null && session.client.level == level;
        }

        public @Nullable TamableAnimal living() {
            if (!active()) return null;
            if (level.getEntity(entityId) instanceof TamableAnimal maid && matches(maid)) return seen(maid);
            long tick = session.connection.tickNow();
            if (tick < nextLookup) return null;
            nextLookup = tick + 10;
            // A maid loaded from a chunk can keep its UUID and receive a new network ID.
            for (var maid : level.getEntitiesOfClass(TamableAnimal.class,
                    session.client.player.getBoundingBox().inflate(5), this::matches)) {
                return seen(maid);
            }
            return null;
        }

        private TamableAnimal seen(TamableAnimal maid) {
            entityId = maid.getId();
            lastSeenOwned = maid.isOwnedBy(session.client.player);
            return maid;
        }

        private boolean matches(TamableAnimal maid) {
            return uuid.equals(maid.getUUID()) && MaidIntegration.isMaid(maid) && maid.isAlive() && !maid.isRemoved();
        }

        public @Nullable TamableAnimal nearby() {
            var maid = living();
            return maid != null && session.editable(maid) ? maid : null;
        }

        public boolean canLocalEdit() {
            if (!active()) return false;
            living();
            return lastSeenOwned || session.operator();
        }

        public boolean canShare() { return nearby() != null && session.sharedAvailable(); }

        public String currentModel() {
            var choice = choice();
            return choice == null ? "" : choice.model();
        }

        public String currentTexture() {
            var choice = choice();
            return choice == null ? "" : choice.texture();
        }

        private @Nullable MaidLocalLooks.Choice choice() {
            return active() ? session.current(uuid, living()) : null;
        }

        public boolean hasLocalOverride() { return active() && session.local.get(uuid) != null; }

        public @Nullable RenderLook currentLook() {
            if (!active()) return null;
            var choice = session.local.get(uuid);
            if (choice != null) return directory(choice.model(), choice.texture());
            var maid = living();
            var ref = session.looks.get(uuid);
            return maid != null && ref != null && ref.look.entityId() == maid.getId() ? session.resolved(ref.look) : null;
        }

        public long apply(String model, String texture, boolean shared) {
            if (shared) {
                var maid = nearby();
                return maid == null ? 0 : session.choose(uuid, maid, model, texture, true);
            }
            return canLocalEdit() ? session.choose(uuid, living(), model, texture, false) : 0;
        }

        public long restoreDefault() {
            return active() ? apply("", "", !hasLocalOverride() && session.sharedAvailable()) : 0;
        }
    }

    public static String currentModel(TamableAnimal maid) {
        var session = ShowcaseClient.maids();
        var choice = session == null ? null : session.current(maid);
        return choice == null ? "" : choice.model();
    }

    public static String currentTexture(TamableAnimal maid) {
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

    public static @Nullable RenderLook renderLook(TamableAnimal maid) {
        var session = ShowcaseClient.maids();
        return session == null ? null : session.observe(maid);
    }

    private boolean editable(TamableAnimal maid) {
        return MaidIntegration.isMaid(maid) && client.level == maid.level() && client.player != null
                && maid.isAlive() && !maid.isRemoved() && client.level.getEntity(maid.getId()) == maid
                && client.player.distanceToSqr(maid) < 25 && authorized(maid);
    }

    private boolean authorized(TamableAnimal maid) {
        return maid.isOwnedBy(client.player) || operator();
    }

    private boolean operator() {
        Policy current = policy.get();
        return current != null && current.operator();
    }

    private boolean sharedAvailable() {
        Policy current = policy.get();
        return current != null && current.maidModels() && !ClientOnlyMode.isForced();
    }

    private @Nullable MaidLocalLooks.Choice current(TamableAnimal maid) {
        return current(maid.getUUID(), maid);
    }

    private @Nullable MaidLocalLooks.Choice current(UUID id, @Nullable TamableAnimal maid) {
        var choice = local.get(id);
        if (choice != null) return choice;
        Ref ref = looks.get(id);
        return ref == null || maid == null || ref.look.entityId() != maid.getId() ? null
                : new MaidLocalLooks.Choice(ref.look.model(), ref.look.texture());
    }

    private long choose(UUID target, @Nullable TamableAnimal maid, String model, String texture, boolean shared) {
        if (pending != null || shared && (maid == null || !editable(maid))) return 0;
        long id = ++requestId;
        boolean reset = model.isEmpty();
        String sourceHash = reset ? null : ClientModelManager.localShowcaseSourceHash(model);
        boolean directory = !reset && (ClientModelManager.isServerDirectoryModel(model) || BundledModels.contains(model));
        var choice = reset ? null : new MaidLocalLooks.Choice(model, texture);
        if (!reset) {
            boolean integrated = !shared && client.isLocalServer() && ClientModelManager.getModelAssemblyMap().containsKey(model);
            if (!choice.valid() || sourceHash == null && !directory && !integrated) return report("directory_denied");
        }
        if (!shared) {
            if (!local.set(target, choice)) return report("appearance_save_failed");
            detach(maid);
            return report(reset ? "maid_local_cleared" : "maid_local_applied");
        }
        if (!sharedAvailable()) return report("denied");
        String label = reset ? "" : ClientModelCatalog.displayPath(model);
        if (label.length() > 128) return report("directory_denied");
        MaidAction action = reset ? MaidAction.RESET : directory ? MaidAction.DIRECTORY : MaidAction.UPLOAD;
        if (action == MaidAction.UPLOAD) {
            if (!policy.get().limits().uploads()) return report("uploads_disabled");
            if (transfers.uploadBusy()) return report("busy");
        }
        var request = new MaidSelect(id, maid.getId(), maid.getUUID(), action, directory ? model : "", texture);
        if (!connection.send(request)) return report("upload_disconnected");
        pending = new Pending(id, maid.getId(), maid.getUUID(), action, connection.tickNow() + REQUEST_TIMEOUT);
        status = "";
        if (action == MaidAction.UPLOAD) transfers.upload(connection, -id, model, label, texture, sourceHash);
        return id;
    }

    private long report(String value) {
        status = value;
        return requestId;
    }

    void ready(long id) {
        if (pending != null && pending.id == id && pending.action == MaidAction.UPLOAD) transfers.acknowledge(connection, -id);
    }

    void result(UploadResult result) {
        if (pending == null || result.intent() != -pending.id) return;
        if (result.ok() && pending.action == MaidAction.UPLOAD) {
            transfers.uploadResult(connection, result);
        } else {
            finish(result.ok(), result.status(), false);
        }
    }

    void uploadStatus(long intent, String value) {
        if (pending == null || intent != -pending.id) return;
        status = value;
        switch (value) {
            case "packing", "uploading", "validating" -> { }
            case "published" -> finish(true, value, false);
            default -> finish(false, value, true);
        }
    }

    private void finish(boolean ok, String value, boolean cancelServer) {
        Pending edit = pending;
        pending = null;
        status = value;
        transfers.cancelUpload(connection, -edit.id);
        if (cancelServer && edit.action == MaidAction.UPLOAD) {
            connection.send(new MaidSelect(edit.id, edit.entityId, edit.maid, MaidAction.CANCEL, "", ""));
        }
        if (ok) {
            if (!local.set(edit.maid, null)) status = "appearance_save_failed";
            if (client.level != null && client.level.getEntity(edit.entityId) instanceof TamableAnimal maid
                    && edit.maid.equals(maid.getUUID())) detach(maid);
        }
    }

    boolean receiving() {
        Policy current = policy.get();
        return current != null && current.maidModels();
    }

    void receive(MaidAppearance look) {
        if (!receiving() || look.entityId() < 0 || look.revision() < 0 || !valid(look)) return;
        Ref old = looks.get(look.maid());
        if (old != null && old.look.revision() > look.revision()) return;
        if (look.model().isEmpty()) {
            gone(look.maid(), look.revision());
            return;
        }
        if (old != null && old.look.equals(look)) return;
        if (old == null && looks.size() >= MAX_REFERENCES) return;
        if (old != null) detach(old.entity);
        looks.put(look.maid(), new Ref(look, connection.tickNow()));
    }

    private static boolean valid(MaidAppearance look) {
        if (look.model().isEmpty()) return look.texture().isEmpty() && look.sha256().isEmpty();
        return ClientModelCatalog.isDirectoryKey(look.model()) && look.texture().indexOf('\0') < 0
                && (look.sha256().isEmpty() || look.packedBytes() > 8 && look.packedBytes() <= MAX_PACKED
                && look.unpackedBytes() > 0 && look.unpackedBytes() <= MAX_UNPACKED);
    }

    void gone(UUID maid, long revision) {
        Ref ref = looks.get(maid);
        if (ref != null && ref.look.revision() <= revision) {
            looks.remove(maid);
            detach(ref.entity);
        }
    }

    void clear() {
        looks.values().forEach(ref -> detach(ref.entity));
        looks.clear();
        if (pending != null) finish(false, "stale", true);
    }

    void detachHash(String hash) {
        looks.values().forEach(ref -> {
            if (hash.equals(ref.look.sha256())) detach(ref.entity);
        });
    }

    private static void detach(TamableAnimal maid) {
        if (maid instanceof MaidRenderAttachment attached) attached.openysm_showcase$setAnimatable(null);
    }

    void tick(ClientLevel level) {
        long now = connection.tickNow();
        if (pending != null && (now > pending.deadline || level == null
                || !(level.getEntity(pending.entityId) instanceof TamableAnimal maid)
                || !pending.maid.equals(maid.getUUID()) || !editable(maid))) {
            finish(false, now > pending.deadline ? "upload_timeout" : "stale", true);
        }
        looks.values().removeIf(ref -> {
            if (ref.entity == null && level != null && level.getEntity(ref.look.entityId()) instanceof TamableAnimal maid
                    && ref.look.maid().equals(maid.getUUID()) && MaidIntegration.isMaid(maid)) ref.entity = maid;
            boolean gone = ref.entity == null ? now - ref.received > VIEW_GRACE : ref.entity.isRemoved();
            if (gone || ref.boundAt >= 0 && now - ref.boundAt > ASSEMBLY_GRACE) {
                detach(ref.entity);
                ref.boundAt = -1;
            }
            return gone;
        });
    }

    private @Nullable RenderLook observe(TamableAnimal maid) {
        if (client.level != maid.level() || client.player == null) return null;
        var choice = local.get(maid.getUUID());
        if (choice != null) return directory(choice.model(), choice.texture());
        Ref ref = looks.get(maid.getUUID());
        if (ref == null || ref.look.entityId() != maid.getId()) return null;
        ref.entity = maid;
        ref.seen = connection.tickNow();
        ref.distance = client.player.distanceToSqr(maid);
        MaidAppearance look = ref.look;
        RenderLook rendered = resolved(look);
        if (rendered != null && !look.sha256().isEmpty()) ref.boundAt = ref.seen;
        return rendered;
    }

    private @Nullable RenderLook resolved(MaidAppearance look) {
        if (look.sha256().isEmpty()) return directory(look.model(), look.texture());
        ModelAssembly assembly = transfers.assembly(look.sha256(), look.packedBytes(), look.unpackedBytes());
        if (assembly == null) return null;
        String texture = texture(assembly, look.texture());
        return texture == null ? null : new RenderLook("showcase:" + look.sha256(), texture, assembly);
    }

    private static @Nullable RenderLook directory(String model, String texture) {
        if (ClientModelManager.requestDirectoryModel(model) || ClientModelManager.isModelPending(model)) return null;
        ModelAssembly assembly = ClientModelManager.getModelContext(model).orElse(null);
        if (assembly == null) return null;
        String resolved = texture(assembly, texture);
        return resolved == null ? null : new RenderLook(model, resolved, assembly);
    }

    private static @Nullable String texture(ModelAssembly assembly, String selected) {
        var bundle = assembly.getAnimationBundle();
        if (bundle == null) return null;
        if (bundle.getTextures().containsKey(selected)) return selected;
        return selected.isEmpty() ? bundle.getDefaultTextureName() : null;
    }

    boolean valid(ShowcaseClientTransfers.Wanted wanted) {
        Ref ref = looks.get(wanted.owner());
        return ref != null && ref.entity != null && !ref.entity.isRemoved() && ref.entity.level() == client.level
                && local.get(wanted.owner()) == null && ref.look.revision() == wanted.revision()
                && ref.look.sha256().equals(wanted.hash()) && ref.look.packedBytes() == wanted.packed()
                && ref.look.unpackedBytes() == wanted.unpacked();
    }

    boolean canStart(ShowcaseClientTransfers.Wanted wanted) {
        Ref ref = looks.get(wanted.owner());
        return ref != null && valid(wanted) && canStart(ref);
    }

    private boolean canStart(Ref ref) {
        return ref.seen >= ref.received + 2 && connection.tickNow() - ref.seen <= VIEW_GRACE
                && client.player != null && !ref.entity.isInvisibleTo(client.player);
    }

    void want(Map<String, ShowcaseClientTransfers.Wanted> wanted) {
        for (Ref ref : looks.values()) {
            MaidAppearance look = ref.look;
            if (look.sha256().isEmpty() || ref.entity == null || ref.entity.isRemoved() || local.get(look.maid()) != null) continue;
            boolean visible = canStart(ref);
            if (!visible && (ref.boundAt < 0 || connection.tickNow() - ref.boundAt > ASSEMBLY_GRACE)) continue;
            var next = new ShowcaseClientTransfers.Wanted(look.maid(), look.revision(), look.sha256(), look.packedBytes(),
                    look.unpackedBytes(), ref.distance, visible, 0, true);
            wanted.merge(next.hash(), next, (old, candidate) -> candidate.canStart()
                    && (!old.canStart() || candidate.distance() < old.distance()) ? candidate : old);
        }
    }

    private record Pending(long id, int entityId, UUID maid, MaidAction action, long deadline) {}

    private static final class Ref {
        final MaidAppearance look;
        final long received;
        TamableAnimal entity;
        long seen = -1;
        long boundAt = -1;
        double distance;

        Ref(MaidAppearance look, long received) {
            this.look = look;
            this.received = received;
        }
    }
}
