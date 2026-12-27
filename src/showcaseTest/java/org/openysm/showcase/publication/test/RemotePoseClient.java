package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.util.Locale;
import java.util.UUID;

/** Optional release fixture. The second client stands still while the observer leaves and returns. */
public final class RemotePoseClient implements ClientModInitializer {
    private static UUID target;
    private enum Phase { FIRST, LEAVE, RETURN, RESUME, DONE }
    private static Phase phase = Phase.FIRST;
    private static RemotePlayer observed;
    private static int startTick, lastTick, frames, missingGround, delayed;
    private static boolean pendingGround;

    @Override public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!client.isRunning() || client.level == null || client.player == null || !ShowcaseClient.available()
                    || !Signals.has("joined-non-op") || Signals.has("quit")) return;
            if (Signals.has("identity-client")) {
                if (ShowcaseClient.mode() != LookProtocol.Mode.PUBLIC) ShowcaseClient.setMode(LookProtocol.Mode.PUBLIC);
                return;
            }
            if (Signals.has("remote-pose") && !Signals.has("remote-pose-report")) RemotePoseProbe.run(client);
            if (target == null && Signals.has("pose-target")) target = UUID.fromString(Signals.read("pose-target"));
            if (phase == Phase.LEAVE && client.player.getX() > 100 && client.level.getPlayerInAnyDimension(target) == null) {
                phase = Phase.RETURN;
                Signals.write("pose-detached", "untracked");
            } else if (phase == Phase.RESUME && pendingGround) {
                observed.setOnGround(true);
                pendingGround = false;
            }
        });
    }

    public static boolean delayGround(Entity entity, boolean value) {
        if (phase != Phase.RETURN || !(entity instanceof RemotePlayer) || !target.equals(entity.getUUID())) return false;
        pendingGround = value;
        delayed++;
        return true;
    }

    public static void drawn(PlayerCapability cap) {
        if (target == null || phase == Phase.LEAVE || phase == Phase.DONE || !(cap.getEntity() instanceof RemotePlayer player)
                || !target.equals(player.getUUID()) || !"default".equals(cap.getModelId())
                || player.distanceToSqr(0.5, 81, 0.5) > 1e-6 || player.getY() != player.yo) return;
        if (phase == Phase.RESUME && !player.onGround()) return;
        if (observed != player) {
            observed = player;
            startTick = player.tickCount;
            lastTick = -1;
            frames = missingGround = 0;
        }
        if (lastTick == player.tickCount) return;
        lastTick = player.tickCount;
        if (!player.onGround()) missingGround++;
        // Allow the initial teleport to finish blending, then require a genuine missing-bit window.
        if (++frames < 4 || lastTick - startTick < 8 || (phase == Phase.RETURN && !pendingGround)) return;
        var main = cap.getAnimationData().getAnimationControllerByName("player.main").selectedClip();
        var leg = cap.getBone(StringPool.getName("RightLeg"));
        double angle = Math.toDegrees(leg.getRotationX() - leg.getInitialRotation().x);
        String name = main == null ? "none" : main.animationName;
        boolean idle = "idle".equals(name) && Math.abs(angle) < 0.01;
        if (phase == Phase.RETURN) idle &= missingGround == frames && delayed > 0;
        String label = phase.name().toLowerCase(Locale.ROOT);
        Signals.write("pose-" + label + ".txt", String.format(Locale.ROOT,
                "world-%s ticks=%d frames=%d rawFalse=%d delayed=%d main=%s rightLeg=%.2f %s%n",
                label, lastTick - startTick, frames, missingGround, delayed, name, angle, idle ? "PASS" : "FAIL"));
        if (phase == Phase.FIRST) {
            phase = Phase.LEAVE;
        } else if (phase == Phase.RETURN) {
            phase = Phase.RESUME;
            startTick = lastTick;
            frames = missingGround = 0;
        } else {
            phase = Phase.DONE;
        }
    }
}
