package org.openysm.showcase.network.message;

import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.capability.VehicleModelCapability;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.openysm.showcase.internal.api.network.PacketContext;

public record C2SCompleteFeedbackPacket(FeedbackData feedbackData) {

    public static void encode(C2SCompleteFeedbackPacket message, FriendlyByteBuf buf) {
        FeedbackData.writeToBuf(message.feedbackData, buf);
    }

    public static C2SCompleteFeedbackPacket decode(FriendlyByteBuf buf) {
        return new C2SCompleteFeedbackPacket(FeedbackData.readFromBuf(buf, false));
    }

    public static void handle(C2SCompleteFeedbackPacket message, PacketContext ctx) {
        if (ctx.isServerSide() && ctx.getSender() != null) {
            ServerPlayer sender = ctx.getSender();
            ctx.enqueueWork(() -> handleOnServer(message, sender));
        }
    }

    private static void handleOnServer(C2SCompleteFeedbackPacket message, ServerPlayer sender) {
        if (message.feedbackData.flags() != sender.getId()) return;
        ModelInfoCapability.get(sender).ifPresent(cap -> {
            cap.applyFeedback(sender, message.feedbackData);
            if (sender.getVehicle() != null && sender.getVehicle().getFirstPassenger() == sender) {
                VehicleModelCapability.get(sender.getVehicle()).ifPresent(vehicleCap ->
                        cap.getMolangVars().ifPresent(map -> vehicleCap.setModel(cap.getModelId(), map)));
            }
        });
    }
}
