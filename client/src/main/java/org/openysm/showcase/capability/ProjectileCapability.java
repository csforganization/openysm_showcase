package org.openysm.showcase.capability;

import org.openysm.showcase.client.entity.GeckoProjectileEntity;
import org.openysm.showcase.molang.runtime.Int2FloatOpenHashMapStruct;
import org.openysm.showcase.capability.fabric.ProjectileCapabilityImpl;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Environment(EnvType.CLIENT)
public class ProjectileCapability extends GeckoProjectileEntity {

    public static Optional<ProjectileCapability> get(Entity entity) {
        return ProjectileCapabilityImpl.get(entity);
    }

    public static Optional<ProjectileCapability> get(Projectile projectile) {
        return ProjectileCapabilityImpl.get(projectile);
    }

    @Nullable
    private Int2FloatOpenHashMapStruct floatProperties;
    @Nullable
    private UUID trackedPlayerOwner;
    private boolean ownerSnapshotReceived;

    public void setTrackedPlayerOwner(@Nullable UUID owner) {
        if (!this.ownerSnapshotReceived || !Objects.equals(this.trackedPlayerOwner, owner)) clearAttachment();
        this.trackedPlayerOwner = owner;
        this.ownerSnapshotReceived = true;
    }

    @Nullable
    public Entity resolveAttachmentOwner() {
        Entity vanilla = this.entity.getOwner();
        if (!this.ownerSnapshotReceived) return vanilla;
        // The directory snapshot describes player owners only. Other actors need the vanilla link.
        if (this.trackedPlayerOwner == null) return vanilla instanceof Player ? null : vanilla;
        if (vanilla instanceof Player && vanilla.getUUID().equals(this.trackedPlayerOwner)
                && !vanilla.isRemoved() && vanilla.level() == this.entity.level()) return vanilla;
        return this.entity.level().getPlayerByUUID(this.trackedPlayerOwner);
    }

    public void clearDirectoryModel() {
        if (!super.modelInitialized) return;
        super.modelInitialized = false;
        setFloatProperties(null);
        setModelId("default");
    }

    public ProjectileCapability(Projectile projectile) {
        super(projectile);
    }

    public void updateModelId(String str) {
        setModelId(str);
        markModelInitialized();
    }

    public void setFloatProperties(Int2FloatOpenHashMap int2FloatOpenHashMap) {
        if (int2FloatOpenHashMap != null) {
            this.floatProperties = new Int2FloatOpenHashMapStruct(int2FloatOpenHashMap);
        } else {
            this.floatProperties = null;
        }
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        super.setupAnim(seekTime, isFirstPerson);
        setAttachmentProperties(this.floatProperties);
    }
}