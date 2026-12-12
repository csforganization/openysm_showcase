package org.openysm.showcase.publication.client;

import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.capability.fabric.client.ProjectileCapabilityClientStore;
import org.openysm.showcase.capability.fabric.client.VehicleCapabilityClientStore;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.animation.molang.struct.RoamingStruct;
import org.openysm.showcase.client.entity.AttachedGeoEntity;
import org.openysm.showcase.client.event.ClientTickEvent;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.publication.LookProtocol.Appearance;
import org.openysm.showcase.publication.LookProtocol.Kind;
import org.openysm.showcase.publication.LookProtocol.Mode;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** Resolves authored attachment models against the current client's owner and passenger relationships. */
@Environment(EnvType.CLIENT)
public final class ShowcaseAttachments {
    private static final int IDLE_TICKS = 100;
    private static final long LOCAL_MODEL_REVISION = -1;
    private static final Set<AttachedGeoEntity<?>> BOUND = Collections.newSetFromMap(new IdentityHashMap<>());
    private static LocalRoamingFrame localRoaming;

    private record LocalRoamingFrame(Player owner, ModelAssembly assembly, RoamingStruct holder, Int2FloatMap values) {}

    private ShowcaseAttachments() {}

    /** Samples the applied local model before this frame can enqueue a writer of its roaming values. */
    public static void sampleLocalRoaming(PlayerCapability player) {
        if (ShowcaseClient.mode() != Mode.LOCAL || ShowcaseClient.isLocalVanilla() || ShowcaseClient.isServerForced()
                || GeneralConfig.DISABLE_PROJECTILE_MODEL.get() || GeneralConfig.DISABLE_SELF_MODEL.get()
                || !player.isModelActive() || !player.isModelReady() || player.getModelAssembly().getProjectileModels().isEmpty()
                || !(player.getServerVarContainer() instanceof RoamingStruct holder)) return;
        // Don't let a new attachment's one-shot controller latch defaults before the owner's @player_init.
        if (player.hasPendingModelInitialization()) return;
        localRoaming = new LocalRoamingFrame(player.getEntity(), player.getModelAssembly(), holder, holder.snapshotLocalValues());
    }

    public static void clearLocalRoamingSample() {
        localRoaming = null;
    }

    public static void prepareForRender(AttachedGeoEntity<?> capability) {
        if (ModelPreviewRenderer.isPreview()) return;
        Entity entity = capability.getEntity();
        var client = Minecraft.getInstance();
        boolean visible = client.player != null
                && (!entity.isInvisibleTo(client.player) || client.shouldEntityAppearGlowing(entity));
        if (!visible) {
            clear(capability);
            BOUND.remove(capability);
            return;
        }
        capability.markAttachmentSeen(ClientTickEvent.getTickCount());
        if (update(capability, true)) BOUND.add(capability);
        else BOUND.remove(capability);
    }

    public static void tick() {
        var level = Minecraft.getInstance().level;
        BOUND.removeIf(capability -> !update(capability, false));
        ProjectileCapabilityClientStore.prune(level);
        VehicleCapabilityClientStore.prune(level);
    }

    /** Only the real attachment render path can request a pull or extend the attachment's lifetime. */
    private static boolean update(AttachedGeoEntity<?> capability, boolean observe) {
        var client = Minecraft.getInstance();
        Entity entity = capability.getEntity();
        if (client.level == null || client.player == null || entity.level() != client.level || entity.isRemoved()
                || ClientTickEvent.getTickCount() - capability.lastAttachmentSeen() > IDLE_TICKS) {
            return clear(capability);
        }
        boolean projectile = entity instanceof Projectile;
        if (projectile ? GeneralConfig.DISABLE_PROJECTILE_MODEL.get() : GeneralConfig.DISABLE_VEHICLE_MODEL.get()) {
            return clear(capability);
        }
        Entity linked = capability instanceof ProjectileCapability projectileCap
                ? projectileCap.resolveAttachmentOwner() : entity.getFirstPassenger();
        if (linked instanceof TamableAnimal maid && MaidIntegration.isMaid(maid)) {
            if (!maid.isAlive() || maid.isRemoved() || maid.level() != client.level
                    || client.level.getEntity(maid.getId()) != maid
                    || (!projectile && maid.getVehicle() != entity)
                    || (maid.isInvisibleTo(client.player) && !client.shouldEntityAppearGlowing(maid))) {
                return clear(capability);
            }
            var look = ShowcaseMaidClient.attachmentLook(maid, observe);
            if (look == null) return clear(capability);
            return bind(capability, maid, look.revision(), look.assembly(),
                    ShowcaseMaidClient.renderedPlayback(maid, look).values(), observe, false);
        }
        if (!(linked instanceof Player owner) || owner.isRemoved() || owner.isSpectator() || owner.level() != client.level
                || (owner != client.player && (client.level.getPlayerByUUID(owner.getUUID()) != owner
                || (owner.isInvisibleTo(client.player) && !client.shouldEntityAppearGlowing(owner))))) {
            return clear(capability);
        }
        if (projectile && owner == client.player) {
            if (ShowcaseClient.isLocalVanilla()) return clear(capability);
            if (ShowcaseClient.mode() == Mode.LOCAL && !ShowcaseClient.isServerForced()) {
                return bindLocalProjectile(capability, owner, observe);
            }
        }
        Appearance look = ShowcaseClient.appearance(owner.getUUID());
        if (look == null || look.kind() != Kind.CUSTOM) return clear(capability);
        if (observe && owner != client.player) ShowcaseClient.observe(owner);
        ModelAssembly assembly = ShowcaseClient.remoteAssembly(owner);
        if (assembly == null && owner != client.player) {
            // A cold replacement may leave the old body on screen. Preserve only an existing exact
            // binding, including its private animation state, on both tick and render paths.
            var shown = ShowcaseModels.applied(owner);
            if (shown == null) return clear(capability);
            var retained = ShowcaseClient.retainedAssembly(owner, shown);
            if (retained == null || !capability.matchesAttachment(owner, shown.revision(), retained)) return clear(capability);
            return true;
        }
        if (assembly == null) {
            String model = ShowcaseClient.localPublicationSource(look);
            if (model != null) assembly = ClientModelManager.getModelContext(model).orElse(null);
        }
        return bind(capability, owner, look.revision(), assembly, look.values(), observe, true);
    }

    private static boolean bindLocalProjectile(AttachedGeoEntity<?> capability, Player owner, boolean observe) {
        var player = PlayerCapability.get(owner).orElse(null);
        if (GeneralConfig.DISABLE_SELF_MODEL.get() || player == null || !player.isModelActive() || !player.isModelReady()) {
            return clear(capability);
        }
        // Use the applied local look, not an advertised appearance or a pending selection.
        var assembly = player.getModelAssembly();
        boolean alreadyBound = capability.matchesAttachment(owner, LOCAL_MODEL_REVISION, assembly);
        if (!observe) return alreadyBound || clear(capability);
        if (!supportsAttachment(capability, assembly)) return clear(capability);
        Int2FloatMap values = Int2FloatMaps.EMPTY_MAP;
        if (player.getServerVarContainer() instanceof RoamingStruct holder) {
            var sample = localRoaming;
            // A model or holder can be replaced after the frame's sample. Never seed it from the previous model.
            if (sample == null || sample.owner() != owner || sample.assembly() != assembly || sample.holder() != holder) {
                return alreadyBound || clear(capability);
            }
            values = sample.values();
        }
        capability.bindLocalAttachment(owner, LOCAL_MODEL_REVISION, assembly, values);
        return true;
    }

    private static boolean bind(AttachedGeoEntity<?> capability, Entity owner, long revision,
                                ModelAssembly assembly, Map<String, ?> values, boolean observe, boolean publishedPlayerLook) {
        if (assembly == null || (!observe && !capability.matchesAttachment(owner, revision, assembly))) {
            return clear(capability);
        }
        if (!supportsAttachment(capability, assembly)) return clear(capability);
        capability.bindAttachment(owner, revision, assembly, values, publishedPlayerLook);
        return true;
    }

    private static boolean supportsAttachment(AttachedGeoEntity<?> capability, ModelAssembly assembly) {
        Entity entity = capability.getEntity();
        var type = entity.getType().builtInRegistryHolder().key().identifier();
        var models = entity instanceof Projectile ? assembly.getProjectileModels() : assembly.getVehicleModels();
        return models.containsKey(type);
    }

    private static boolean clear(AttachedGeoEntity<?> capability) {
        capability.clearAttachment();
        return false;
    }
}
