package org.openysm.showcase.publication.server;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.EntityLoadData;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.level.storage.ValueInput;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Link a saved, successfully revived Liequan maid to an unfinished appearance write. */
public final class MaidRecovery {
    private static final String KEY = "openysm_showcase_server:maid_recovery";
    private static final AttachmentType<UUID> READ = AttachmentRegistry.create(Identifier.parse(KEY));

    private MaidRecovery() {}

    /** Called after serialization of a region entity, never on a film, slab, photo or generic entity save. */
    public static void markRegion(Entity entity, CompoundTag tag) {
        if (entity instanceof TamableAnimal maid) {
            var death = ((AttachmentTarget) maid).getAttached(ShowcaseMaidServer.REVIVAL_RETRY);
            if (death != null && maid.isAlive() && maid.getOwnerReference() != null
                    && death.acceptsRecovery(maid.getUUID(), maid.getOwnerReference().getUUID(), death.recovery())) {
                tag.store(KEY, UUIDUtil.CODEC, death.recovery());
            }
        }
        if (!entity.isVehicle()) return;
        // Passengers are nested inside the vehicle, possibly with non-persistent passengers omitted.
        var passengers = entity.getPassengers();
        for (int i = 0; i < passengers.size(); i++) {
            var child = passengers.get(i);
            if (!(child instanceof TamableAnimal) && !child.isVehicle()) continue;
            for (var entry : tag.getListOrEmpty(Entity.TAG_PASSENGERS)) {
                if (entry instanceof CompoundTag nested && child.getUUID().equals(nested.read(Entity.TAG_UUID, UUIDUtil.CODEC).orElse(null))) {
                    markRegion(child, nested);
                    break;
                }
            }
        }
    }

    /** Reading an entity is insufficient. This untrusted candidate cannot propagate to the next save. */
    public static void readCandidate(Entity entity, ValueInput input) {
        if (!(entity.level() instanceof ServerLevel)) return;
        var marker = input.read(KEY, UUIDUtil.CODEC).orElse(null);
        if (marker != null) ((AttachmentTarget) entity).setAttached(READ, marker);
    }

    static @Nullable UUID takeRegionMarker(TamableAnimal maid) {
        var target = (AttachmentTarget) maid;
        var marker = target.getAttached(READ);
        if (marker == null) return null;
        target.removeAttached(READ);
        return ((EntityLoadData) maid).isLoadedFromDisk() ? marker : null;
    }
}
