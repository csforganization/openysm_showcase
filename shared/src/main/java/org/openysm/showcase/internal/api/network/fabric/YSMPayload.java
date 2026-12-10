package org.openysm.showcase.internal.api.network.fabric;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** The vanilla payload frame already gives the size. YSM starts at byte zero; no extra length prefix. */
public record YSMPayload(Type<YSMPayload> type, byte[] data) implements CustomPacketPayload {
    static StreamCodec<RegistryFriendlyByteBuf, YSMPayload> codec(Type<YSMPayload> type) {
        return StreamCodec.of(
                (buf, payload) -> buf.writeBytes(payload.data),
                buf -> {
                    byte[] data = new byte[buf.readableBytes()];
                    buf.readBytes(data);
                    return new YSMPayload(type, data);
                }
        );
    }
}
