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
    @Unique private static int showcase$beforeDisconnect;

    @Inject(method = "reconcile", at = @At(value = "INVOKE",
            target = "Lorg/openysm/showcase/publication/server/CarpetBots;mayUse(Lnet/minecraft/server/level/ServerPlayer;)Z"))
    private static void showcase$disconnect(MinecraftServer server, Collection<?> peers, CallbackInfo ci)
            throws IOException, InterruptedException {
        if (showcase$lastTick == server.getTickCount()) return;
        showcase$lastTick = server.getTickCount();
        Path request = Path.of("disconnect-request");
        if (!Files.isRegularFile(request)) return;
        String name = Files.readString(request);
        if (peers.size() != (name.isEmpty() ? 2 : 1) || !Files.deleteIfExists(request)) return;
        var viewer = server.getPlayerList().getPlayerByName(name.isEmpty() ? "ProbeViewer" : name).connection;
        // With a single client the actual for-loop is already on its final element. Keep a
        // second iterator at its first element to exercise the same fail-fast check.
        var active = peers.iterator();
        showcase$beforeDisconnect = peers.size();
        var closed = new CountDownLatch(1);
        // Registered after Showcase, so its disconnect callback has returned when the latch opens.
        ServerPlayConnectionEvents.DISCONNECT.register((handler, owner) -> {
            if (handler == viewer && !owner.isSameThread()) closed.countDown();
        });
        Files.createFile(Path.of("disconnect-ready"));
        if (!closed.await(8, TimeUnit.SECONDS)) throw new AssertionError("No off-thread viewer disconnect");
        active.next();
    }

    @Inject(method = "reconcile", at = @At("RETURN"))
    private static void showcase$stablePeers(MinecraftServer server, Collection<?> peers, CallbackInfo ci) {
        if (showcase$beforeDisconnect != 0 && server.getTickCount() == showcase$lastTick && peers.size() != showcase$beforeDisconnect) {
            throw new AssertionError("Disconnect changed the peer collection during reconciliation");
        }
    }

    @Inject(method = "reconcile", at = @At("HEAD"))
    private static void showcase$cleanup(MinecraftServer server, Collection<?> peers, CallbackInfo ci) throws IOException {
        if (showcase$beforeDisconnect != 0 && server.getTickCount() != showcase$lastTick
                && peers.size() == showcase$beforeDisconnect - 1) {
            Files.createFile(Path.of("disconnect-complete"));
            showcase$beforeDisconnect = 0;
        }
    }
}
