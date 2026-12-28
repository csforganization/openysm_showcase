package org.openysm.showcase.model;

import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SModelSyncPayload;
import org.openysm.showcase.util.YSMThreadPool;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Hold old work past replacement, logout and reload without scheduling real sockets or game clients. */
public final class DirectorySessionGameTest {
    @GameTest
    public void directoryReloadBurstRetainsEveryLiveReply(GameTestHelper helper) throws InterruptedException {
        // A batch reload can get all replies before either directory worker is free. Leave
        // them queued until logout so this test only measures admission, without any sockets.
        var ready = new CountDownLatch(2);
        var resume = new CountDownLatch(1);
        var channels = new ArrayList<EmbeddedChannel>();
        var connections = new java.util.HashMap<UUID, Connection>();
        int admitted = 0;
        try {
            for (int i = 0; i < 2; i++) YSMThreadPool.submitSync(() -> {
                ready.countDown();
                try {
                    resume.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            if (!ready.await(5, TimeUnit.SECONDS)) helper.fail("Missing directory workers");
            for (int i = 0; i < 96; i++) {
                var id = UUID.randomUUID();
                var connection = new Connection(PacketFlow.SERVERBOUND);
                channels.add(new EmbeddedChannel(connection));
                connections.put(id, connection);
                if (!NetworkHandler.negotiateChannel(connection, "3")) helper.fail("Missing negotiated connection");
                var previous = ServerModelManager.beginSync(id, connection);
                previous.pendingReplyKey = new byte[56];
                var stale = new C2SModelSyncPayload(previous.exchange, new byte[128]);
                ServerModelManager.queueDirectoryReply(id, connection, stale);
                var state = ServerModelManager.beginSync(id, connection);
                state.pendingReplyKey = new byte[56];
                ServerModelManager.queueDirectoryReply(id, connection, stale);
                if (state.replyQueued.get() || ServerModelManager.queuedDirectoryJobs() != i) {
                    helper.fail("Reload retained old work or admitted a stale reply");
                }
                var reply = new C2SModelSyncPayload(state.exchange, new byte[128]);
                ServerModelManager.queueDirectoryReply(id, connection, reply);
                ServerModelManager.queueDirectoryReply(id, connection, reply);
                if (state.replyQueued.get()) admitted++;
            }
            if (admitted != connections.size()) helper.fail("Directory replies admitted " + admitted + " of " + connections.size());
            if (ServerModelManager.queuedDirectoryJobs() != admitted) helper.fail("Directory work not coalesced");
            connections.forEach(ServerModelManager::endPlayerSync);
            if (ServerModelManager.queuedDirectoryJobs() != 0) helper.fail("Logout retained pending directory work");
            helper.succeed();
        } finally {
            connections.forEach(ServerModelManager::endPlayerSync);
            resume.countDown();
            channels.forEach(EmbeddedChannel::finishAndReleaseAll);
        }
    }

    @GameTest
    public void onlyLocalPickerNeedsDirectoryIcons(GameTestHelper helper) throws IOException {
        var source = Files.createTempDirectory("showcase-pack-source-");
        var pack = source.resolve("textures");
        var metadata = pack.resolve("ysm-pack.json");
        var icon = pack.resolve("ysm-pack.png");
        try {
            Files.createDirectory(pack);
            Files.writeString(metadata, "{\"name\":\"Album\"}");
            byte[] image = new byte[65536];
            Files.write(icon, image);
            for (boolean served : new boolean[]{true, false}) {
                var scan = new ModelCatalogScanner.ModelScan(source, new byte[56], new ConcurrentHashMap<>(),
                        source.resolve("catalog.json"), false, false);
                scan.servedDirectory = served;
                ModelCatalogScanner.scanSource(source, scan);
                var record = scan.packs.get("textures/");
                if (record == null || !"Album".equals(record.name)) helper.fail("Missing pack metadata");
                if (served ? record.iconData != null : !Arrays.equals(image, record.iconData)) {
                    helper.fail("Directory scan retained the wrong icon data");
                }
            }
            helper.succeed();
        } finally {
            Files.deleteIfExists(icon);
            Files.deleteIfExists(metadata);
            Files.deleteIfExists(pack);
            Files.deleteIfExists(source);
        }
    }

    @GameTest(maxTicks = 1200)
    public void delayedDirectoryWorkCannotReplaceReconnectedPlayer(GameTestHelper helper) {
        UUID id = UUID.randomUUID();
        Connection first = new Connection(PacketFlow.SERVERBOUND);
        Connection second = new Connection(PacketFlow.SERVERBOUND);
        var oldChannel = new EmbeddedChannel(first);
        var newChannel = new EmbeddedChannel(second);
        try {
            if (!NetworkHandler.negotiateChannel(first, "3") || !NetworkHandler.negotiateChannel(second, "3")) {
                helper.fail("Could not negotiate two independent directory connections");
            }
            var old = ServerModelManager.beginSync(id, first);
            if (!ServerModelManager.current(id, old)) helper.fail("First directory request was not registered");
            var replacement = ServerModelManager.beginSync(id, second);
            ServerModelManager.endPlayerSync(id, first);
            if (ServerModelManager.current(id, old) || !ServerModelManager.current(id, replacement)) {
                helper.fail("Late work or a late logout invalidated the new connection");
            }
            var server = helper.getLevel().getServer();
            var finished = new java.util.concurrent.atomic.AtomicReference<ModelLoadResult>();
            if (!ServerModelManager.loadModels(result -> {
                if (!server.isSameThread()) throw new AssertionError("Directory applied off the game thread");
                finished.set(result);
            })) helper.fail("Directory reload was rejected");
            if (finished.get() != null || !ServerModelManager.current(id, replacement)) {
                helper.fail("The server thread waited for the scan or dropped the previous catalog early");
            }
            if (ServerModelManager.loadModels(null)) helper.fail("Concurrent directory scan accepted");
            helper.succeedWhen(() -> {
                var result = finished.get();
                if (result == null) helper.fail("Waiting for the directory scan");
                try {
                    if (!result.isSuccess() || ServerModelManager.current(id, replacement)) {
                        helper.fail("A catalog from before a reload is still active");
                    }
                    var fresh = ServerModelManager.beginSync(id, second);
                    if (!ServerModelManager.current(id, fresh)) helper.fail("Fresh directory not available");
                    ServerModelManager.endPlayerSync(id, second);
                    if (ServerModelManager.current(id, fresh)) helper.fail("Disconnect retained an active transfer");
                } finally {
                    ServerModelManager.endPlayerSync(id, second);
                    newChannel.finishAndReleaseAll();
                }
            });
        } catch (RuntimeException | Error failed) {
            ServerModelManager.endPlayerSync(id, second);
            newChannel.finishAndReleaseAll();
            throw failed;
        } finally {
            ServerModelManager.endPlayerSync(id, first);
            oldChannel.finishAndReleaseAll();
        }
    }
}
