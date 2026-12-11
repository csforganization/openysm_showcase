package org.openysm.showcase.model;

import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.objects.Object2FloatArrayMap;
import net.minecraft.network.FriendlyByteBuf;
import org.openysm.showcase.network.message.FeedbackData;

public final class DirectoryFeedbackSmoke {
    public static void main(String[] args) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var values = new Object2FloatArrayMap<String>();
            values.put("界".repeat(FeedbackData.MAX_KEY_LENGTH), 0.5f);
            for (int i = 1; i < FeedbackData.MAX_VALUES; i++) values.put("variable_" + i, -i);
            var delta = new FeedbackData(123, values, 456);
            FeedbackData.writeToBuf(delta, buffer);
            require(delta.equals(FeedbackData.readFromBuf(buffer)) && !buffer.isReadable(), "Maximal valid batch round-trips");
            require(!FeedbackData.validValue("", 0) && !FeedbackData.validValue("x", Float.NaN)
                    && !FeedbackData.validValue("x".repeat(FeedbackData.MAX_KEY_LENGTH + 1), 0), "Invalid values are not queued");
            System.out.println("Directory feedback passed: maximal valid batch and value boundaries");
        } finally {
            buffer.release();
        }
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
