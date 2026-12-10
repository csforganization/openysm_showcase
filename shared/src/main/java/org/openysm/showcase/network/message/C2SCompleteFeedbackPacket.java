package org.openysm.showcase.network.message;

import net.minecraft.network.FriendlyByteBuf;

public record C2SCompleteFeedbackPacket(FeedbackData feedbackData) {

    public static void encode(C2SCompleteFeedbackPacket message, FriendlyByteBuf buf) {
        FeedbackData.writeToBuf(message.feedbackData, buf);
    }

    public static C2SCompleteFeedbackPacket decode(FriendlyByteBuf buf) {
        return new C2SCompleteFeedbackPacket(FeedbackData.readFromBuf(buf, false));
    }
}
