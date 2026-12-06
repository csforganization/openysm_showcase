package org.openysm.showcase.internal.api.network.fabric;

import net.minecraft.network.FriendlyByteBuf;
import org.openysm.showcase.internal.api.network.PacketContext;
import org.openysm.showcase.internal.api.network.PacketDirection;

import java.util.function.BiConsumer;
import java.util.function.Function;

record Codec<T>(Class<T> type, BiConsumer<T, FriendlyByteBuf> encoder, Function<FriendlyByteBuf, T> decoder, BiConsumer<T, PacketContext> handler, PacketDirection direction) {
    void encode(Object packet, FriendlyByteBuf buf) {
        encoder.accept(type.cast(packet), buf);
    }

    void dispatch(FriendlyByteBuf buf, PacketContext ctx) {
        handler.accept(decoder.apply(buf), ctx);
    }
}
