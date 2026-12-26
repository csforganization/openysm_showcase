package org.openysm.showcase.publication;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.openysm.showcase.network.NetworkHandler;

import java.util.TreeSet;

/** Read each actual embedded core, including the additional payloads of multi-version distributions. */
public final class DistributionChannels {
    private DistributionChannels() {}

    public static void main(String[] args) throws ReflectiveOperationException {
        var channels = new TreeSet<String>();
        channels.add(NetworkHandler.CHANNEL_ID.toString());
        for (Class<?> packet : LookProtocol.class.getDeclaredClasses()) {
            if (!CustomPacketPayload.class.isAssignableFrom(packet)) continue;
            var type = (CustomPacketPayload.Type<?>) packet.getField("TYPE").get(null);
            if (!channels.add(type.id().toString())) throw new AssertionError("Duplicate Showcase channel");
        }
        if (!channels.contains(LookProtocol.ToServer.TYPE.id().toString())
                || !channels.contains(LookProtocol.ToClient.TYPE.id().toString())) {
            throw new AssertionError("Missing appearance channels");
        }
        System.out.println("Showcase channels " + String.join(" ", channels));
    }
}
