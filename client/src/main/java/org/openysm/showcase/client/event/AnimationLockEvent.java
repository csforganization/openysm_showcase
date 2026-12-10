package org.openysm.showcase.client.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.input.AnimationRouletteKey;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SPlayAnimationPacket;
import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.util.InputUtil;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.client.ClientRawInputEvent;
import dev.architectury.event.events.client.ClientTickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;

public class AnimationLockEvent {

    private static boolean animationLocked = false;

    private AnimationLockEvent() {
    }

    public static void register() {
        ClientRawInputEvent.KEY_PRESSED.register((client, action, event) -> {
            if (OpenYsmShowcase.isAvailable() && action == 1 && client.player != null && InputUtil.isPlayerReady()
                    && InputUtil.isKeyPressed(event, AnimationRouletteKey.KEY_LOCK)) {
                toggleLock();
            }
            return EventResult.pass();
        });
        ClientTickEvent.CLIENT_POST.register(AnimationLockEvent::onClientTick);
    }

    private static void onClientTick(Minecraft client) {
        LocalPlayer localPlayer;
        if (OpenYsmShowcase.isAvailable() && !animationLocked && (localPlayer = client.player) != null && isPlayerMoving(localPlayer)) {
            PlayerCapability.get(localPlayer).ifPresent(cap -> {
                if (cap.isModelSwitching() && !cap.selectedHoldComplete()) {
                    if (ShowcaseModels.playSelectedAction("")) return;
                    cap.clearModelSwitch();
                    if (YSMChannelClientImpl.isClientConnected()) {
                        YSMChannelClientImpl.sendToServer(C2SPlayAnimationPacket.createDefault());
                    }
                }
            });
        }
    }

    public static boolean isPlayerMoving(LocalPlayer localPlayer) {
        ClientInput input = localPlayer.input;
        if (input == null) {
            return false;
        }
        net.minecraft.world.phys.Vec2 move = input.getMoveVector();
        return isSignificantImpulse(move.x) || isSignificantImpulse(move.y) || input.keyPresses.jump() || input.keyPresses.shift();
    }

    private static boolean isSignificantImpulse(float impulse) {
        return Math.abs(impulse) > 1.0E-5f;
    }

    public static void toggleLock() {
        animationLocked = !animationLocked;
    }

    public static boolean isLocked() {
        return animationLocked;
    }
}