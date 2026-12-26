package org.openysm.showcase.publication.server;

import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.openysm.showcase.publication.server.ShowcaseServer.Peer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Exercise the registered Fabric callback with a live iterator and no graphical clients. */
public final class DisconnectGameTest {
    @GameTest(maxTicks = 100)
    public void disconnectDuringTraversalAndReconnect(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        var peers = peers(server);
        var leaving = new Peer(helper.makeMockServerPlayerInLevel(), 1);
        var player = helper.makeMockServerPlayerInLevel();
        var replacement = new Peer(player, 3);
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        boolean scheduled = false;
        try {
            var pending = new ServerGamePacketListenerImpl(server, connection, player,
                    CommonListenerCookie.createInitial(player.getGameProfile(), false));
            var old = new Peer(player.getUUID(), pending, 2);
            if (old.id.equals(leaving.id) || old.connection == replacement.connection) {
                helper.fail("Expected distinct players and two connections for the returning player");
            }
            peers.put(leaving.id, leaving);
            peers.put(old.id, old);
            var iterator = peers.values().iterator();
            iterator.next();
            // Model channelInactive at the precise point that used to invalidate Carpet's iterator.
            var disconnect = ServerPlayConnectionEvents.DISCONNECT.invoker();
            var network = new FutureTask<Void>(() -> {
                disconnect.onPlayDisconnect(leaving.connection, server);
                return null;
            });
            Thread.ofPlatform().daemon().name("showcase-test-disconnect").start(network);
            network.get(10, TimeUnit.SECONDS);
            // A callback on the main thread must also leave the current pass undisturbed.
            disconnect.onPlayDisconnect(old.connection, server);
            iterator.next();
            if (peers.get(leaving.id) != leaving || peers.get(old.id) != old) {
                helper.fail("Disconnect edited the active peer traversal");
            }
            player.connection = replacement.connection;
            peers.put(replacement.id, replacement);
            helper.runAfterDelay(3, () -> {
                try {
                    if (peers.containsKey(leaving.id)) helper.fail("Queued removal did not run");
                    if (peers.get(replacement.id) != replacement) helper.fail("Late cleanup removed a new connection");
                    helper.succeed();
                } finally {
                    peers.remove(leaving.id);
                    peers.remove(replacement.id);
                }
            });
            scheduled = true;
        } finally {
            player.connection = replacement.connection;
            if (!scheduled) {
                peers.remove(leaving.id);
                peers.remove(replacement.id);
            }
            channel.finishAndReleaseAll();
        }
    }

    // Use the actual registered server and its table. Test fixtures must not add public mutation APIs.
    @SuppressWarnings("unchecked")
    private static Map<UUID, Peer> peers(MinecraftServer server) throws ReflectiveOperationException {
        var servers = ShowcaseServer.class.getDeclaredField("SERVERS");
        servers.setAccessible(true);
        var state = ((Map<MinecraftServer, ShowcaseServer>) servers.get(null)).get(server);
        if (state == null) throw new IllegalStateException("Showcase did not attach to the test server");
        var field = ShowcaseServer.class.getDeclaredField("peers");
        field.setAccessible(true);
        return (Map<UUID, Peer>) field.get(state);
    }
}
