package org.openysm.showcase.publication.test.mixin;

import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Opt-in isolated server only. Hold the first iteration open while a real TCP viewer exits. */
@Mixin(targets = "org.openysm.showcase.publication.server.CarpetBots")
abstract class CarpetDisconnectMixin {
    @Unique private static int showcase$lastTick = -1;
    @Unique private static boolean showcase$awaitingCleanup;

    @Inject(method = "reconcile", at = @At(value = "INVOKE",
            target = "Lorg/openysm/showcase/publication/server/CarpetBots;mayUse(Lnet/minecraft/server/level/ServerPlayer;)Z"))
    private static void showcase$disconnect(MinecraftServer server, Collection<?> peers, CallbackInfo ci)
            throws IOException, InterruptedException {
        if (showcase$lastTick == server.getTickCount()) return;
        showcase$lastTick = server.getTickCount();
        if (showcase$awaitingCleanup && peers.size() == 1) {
            Files.createFile(Path.of("disconnect-complete"));
            showcase$awaitingCleanup = false;
        }
        if (peers.size() != 2 || !Files.deleteIfExists(Path.of("disconnect-request"))) return;
        var viewer = server.getPlayerList().getPlayerByName("ProbeViewer").connection;
        var closed = new CountDownLatch(1);
        // Registered after Showcase, so its disconnect callback has returned when the latch opens.
        ServerPlayConnectionEvents.DISCONNECT.register((handler, owner) -> {
            if (handler == viewer && !owner.isSameThread()) closed.countDown();
        });
        Files.createFile(Path.of("disconnect-ready"));
        if (!closed.await(8, TimeUnit.SECONDS)) throw new AssertionError("No off-thread viewer disconnect");
        showcase$awaitingCleanup = true;
    }

    @Inject(method = "reconcile", at = @At("RETURN"))
    private static void showcase$stablePeers(MinecraftServer server, Collection<?> peers, CallbackInfo ci) {
        if (showcase$awaitingCleanup && peers.size() != 2) {
            throw new AssertionError("Disconnect changed the peer collection during reconciliation");
        }
    }
}
