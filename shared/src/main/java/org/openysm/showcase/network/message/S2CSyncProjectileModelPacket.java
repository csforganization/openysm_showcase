package org.openysm.showcase.network.message;

import org.openysm.showcase.model.format.AttachmentModelState;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.Projectile;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public class S2CSyncProjectileModelPacket {

    private final int entityId;
    @Nullable
    private final UUID playerOwner;
    private final AttachmentModelState capability;
    private final Int2FloatOpenHashMap floatMap;

    private S2CSyncProjectileModelPacket(int entityId, @Nullable UUID playerOwner,
                                        AttachmentModelState capability, Int2FloatOpenHashMap floatMap) {
        this.entityId = entityId;
        this.playerOwner = playerOwner;
        this.capability = capability;
        this.floatMap = floatMap;
    }

    public S2CSyncProjectileModelPacket(Projectile projectile, AttachmentModelState capability) {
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
        AttachmentModelState cap = new AttachmentModelState();
        if (nbt != null) {
            cap.deserializeNBT(nbt);
        }
        Object2FloatOpenHashMap<String> objectMap = cap.getMolangVars();
        Int2FloatOpenHashMap floatMap = new Int2FloatOpenHashMap();
        objectMap.object2FloatEntrySet().fastForEach(entry -> floatMap.put(StringPool.computeIfAbsent(entry.getKey()), entry.getFloatValue()));
        return new S2CSyncProjectileModelPacket(entityId, playerOwner, cap, floatMap);
    }

    int entityId() {
        return entityId;
    }

    @Nullable UUID playerOwner() {
        return playerOwner;
    }

    AttachmentModelState capability() {
        return capability;
    }

    Int2FloatOpenHashMap floatMap() {
        return floatMap;
    }
}
