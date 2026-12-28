package org.openysm.showcase.internal.api.network.fabric;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.ServerDirectoryPackets;

/** Directory receiver for the logical server (including a co-installed LAN host). */
public final class YSMChannelServerImpl {
    private YSMChannelServerImpl() {}

    public static void registerReceiver() {
        ServerPlayNetworking.registerGlobalReceiver(YSMChannelImpl.payloadType(), (payload, context) -> {
            if (!ServerModelManager.isHosting()) return;
            ServerPlayer player = context.player();
            Connection connection = NetworkHandler.getPlayerConnection(player);
            if (connection != null) {
                YSMChannelImpl.dispatch(payload, new ServerPacketContext(player.level().getServer(), player, connection),
                        ServerDirectoryPackets::receive);
            }
        });
    }
}
