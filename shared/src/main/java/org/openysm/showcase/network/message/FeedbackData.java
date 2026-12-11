package org.openysm.showcase.network.message;

import io.netty.handler.codec.DecoderException;
import it.unimi.dsi.fastutil.objects.Object2FloatArrayMap;
import net.minecraft.network.FriendlyByteBuf;

/** A bounded roaming-variable delta for one directory model on the sending player. */
public record FeedbackData(int entityId, Object2FloatArrayMap<String> stringValues, int flags) {
    public static final int MAX_VALUES = 64;
    public static final int MAX_KEY_LENGTH = 32;

    public static boolean validValue(String key, float value) {
        return key != null && !key.isEmpty() && key.length() <= MAX_KEY_LENGTH && Float.isFinite(value);
    }

    public static void writeToBuf(FeedbackData message, FriendlyByteBuf buf) {
        if (message.stringValues.size() > MAX_VALUES) throw new IllegalArgumentException("Too many feedback values");
        buf.writeInt(message.entityId);
        buf.writeVarInt(message.flags);
        buf.writeByte(message.stringValues.size());
        message.stringValues.object2FloatEntrySet().fastForEach(entry -> {
            if (!validValue(entry.getKey(), entry.getFloatValue())) throw new IllegalArgumentException("Invalid feedback value");
            buf.writeUtf(entry.getKey(), MAX_KEY_LENGTH);
            buf.writeFloat(entry.getFloatValue());
        });
    }

    public static FeedbackData readFromBuf(FriendlyByteBuf buf) {
        int modelHash = buf.readInt();
        int playerId = buf.readVarInt();
        int count = buf.readUnsignedByte();
        if (count > MAX_VALUES) throw new DecoderException("Too many feedback values");
        var values = new Object2FloatArrayMap<String>(count);
        for (int i = 0; i < count; i++) {
            String key = buf.readUtf(MAX_KEY_LENGTH);
            float value = buf.readFloat();
            if (!validValue(key, value) || values.containsKey(key)) throw new DecoderException("Invalid feedback value");
            values.put(key, value);
        }
        return new FeedbackData(modelHash, values, playerId);
    }
}
