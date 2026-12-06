package org.openysm.showcase.network.message;

import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.capability.ProjectileModelCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.event.EntityJoinCallbackEvent;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.api.network.PacketContext;

import java.util.UUID;

public class S2CSyncProjectileModelPacket {

    private final int entityId;
    @Nullable
    private final UUID playerOwner;
    private final ProjectileModelCapability capability;
    private final Int2FloatOpenHashMap floatMap;

    private S2CSyncProjectileModelPacket(int entityId, @Nullable UUID playerOwner,
                                        ProjectileModelCapability capability, Int2FloatOpenHashMap floatMap) {
        this.entityId = entityId;
        this.playerOwner = playerOwner;
        this.capability = capability;
        this.floatMap = floatMap;
    }

    public S2CSyncProjectileModelPacket(Projectile projectile, ProjectileModelCapability capability) {
        this(projectile.getId(), projectile.getOwner() instanceof ServerPlayer player ? player.getUUID() : null,
                capability, new Int2FloatOpenHashMap());
    }

    public static void encode(S2CSyncProjectileModelPacket message, FriendlyByteBuf buf) {
        buf.writeVarInt(message.entityId);
        buf.writeBoolean(message.playerOwner != null);
        if (message.playerOwner != null) buf.writeUUID(message.playerOwner);
        buf.writeNbt(message.capability.serializeNBT());
    }

    public static S2CSyncProjectileModelPacket decode(FriendlyByteBuf buf) {
        int entityId = buf.readVarInt();
        UUID playerOwner = buf.readBoolean() ? buf.readUUID() : null;
        CompoundTag nbt = buf.readNbt();
        ProjectileModelCapability cap = new ProjectileModelCapability();
        if (nbt != null) {
            cap.deserializeNBT(nbt);
        }
        Object2FloatOpenHashMap<String> objectMap = cap.getMolangVars();
        Int2FloatOpenHashMap floatMap = new Int2FloatOpenHashMap();
        objectMap.object2FloatEntrySet().fastForEach(entry -> floatMap.put(StringPool.computeIfAbsent(entry.getKey()), entry.getFloatValue()));
        return new S2CSyncProjectileModelPacket(entityId, playerOwner, cap, floatMap);
    }

    public static void handle(S2CSyncProjectileModelPacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            EntityJoinCallbackEvent.addCallback(message.entityId, message::handleCapability);
        }
    }

    @Environment(EnvType.CLIENT)
    private void handleCapability(Entity entity) {
        ProjectileCapability.get(entity).ifPresent(projectileCapability -> {
            projectileCapability.setTrackedPlayerOwner(this.playerOwner);
            String modelId = this.capability.getOwnerModelId();
            if (this.capability.isInitialized() && ClientModelCatalog.isDirectoryKey(modelId)) {
                projectileCapability.setFloatProperties(this.floatMap);
                projectileCapability.updateModelId(modelId);
            } else {
                projectileCapability.clearDirectoryModel();
            }
        });
    }
}