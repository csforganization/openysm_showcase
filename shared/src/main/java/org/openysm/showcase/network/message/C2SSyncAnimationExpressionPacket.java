package org.openysm.showcase.network.message;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.network.FriendlyByteBuf;

public class C2SSyncAnimationExpressionPacket {

    private final FloatArrayList floatData;

    public C2SSyncAnimationExpressionPacket(FloatArrayList floatData) {
        this.floatData = floatData;
    }

    public static void encode(C2SSyncAnimationExpressionPacket message, FriendlyByteBuf buf) {
        buf.writeByte(message.floatData.size());
        for (Float floatDatum : message.floatData) {
            buf.writeFloat(floatDatum);
        }
    }

    public static C2SSyncAnimationExpressionPacket decode(FriendlyByteBuf buf) {
        int size = buf.readByte();
        FloatArrayList floatArrayList = new FloatArrayList(size);
        for (int i = 0; i < size; i++) {
            floatArrayList.add(buf.readFloat());
        }
        return new C2SSyncAnimationExpressionPacket(floatArrayList);
    }

    FloatArrayList floatData() {
        return floatData;
    }
}
