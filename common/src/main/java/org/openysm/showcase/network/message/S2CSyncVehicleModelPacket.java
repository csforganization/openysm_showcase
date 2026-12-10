package org.openysm.showcase.network.message;

import org.openysm.showcase.model.format.AttachmentModelState;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

public class S2CSyncVehicleModelPacket {

    private final int entityId;

    private final AttachmentModelState capability;

    private final Int2FloatOpenHashMap floatMap;

    public S2CSyncVehicleModelPacket(int entityId, AttachmentModelState capability, Int2FloatOpenHashMap floatMap) {
        this.entityId = entityId;
        this.capability = capability;
        this.floatMap = floatMap;
    }

    public S2CSyncVehicleModelPacket(int entityId, AttachmentModelState capability) {
        this(entityId, capability, new Int2FloatOpenHashMap(0));
    }

    public static void encode(S2CSyncVehicleModelPacket message, FriendlyByteBuf friendlyByteBuf) {
        friendlyByteBuf.writeVarInt(message.entityId);
        friendlyByteBuf.writeNbt(message.capability.serializeNBT());
    }

    public static S2CSyncVehicleModelPacket decode(FriendlyByteBuf buf) {
        int varInt = buf.readVarInt();
        CompoundTag nbt = buf.readNbt();
        AttachmentModelState cap = new AttachmentModelState();
        if (nbt != null) {
            cap.deserializeNBT(nbt);
        }
        Object2FloatOpenHashMap<String> objectMap = cap.getMolangVars();
        Int2FloatOpenHashMap floatMap = new Int2FloatOpenHashMap();
        objectMap.object2FloatEntrySet().fastForEach(entry -> floatMap.put(StringPool.computeIfAbsent(entry.getKey()), entry.getFloatValue()));
        return new S2CSyncVehicleModelPacket(varInt, cap, floatMap);
    }

    int entityId() {
        return entityId;
    }

    AttachmentModelState capability() {
        return capability;
    }

    Int2FloatOpenHashMap floatMap() {
        return floatMap;
    }
}
