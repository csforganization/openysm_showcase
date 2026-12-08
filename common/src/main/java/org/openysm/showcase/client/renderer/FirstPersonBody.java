package org.openysm.showcase.client.renderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.geckolib3.util.RenderUtils;
import org.openysm.showcase.internal.compat.firstperson.FirstPersonCompat;
import org.openysm.showcase.internal.compat.gun.swarfare.SWarfareCompat;
import org.openysm.showcase.internal.compat.realcamera.RealCameraCompat;
import org.openysm.showcase.publication.client.ShowcaseClient;

/** Coordinates the local world avatar with the later camera-space hand pass. */
public final class FirstPersonBody {
    // Both submission passes run on the render thread, world first, then hands.
    private static LocalPlayer renderedPlayer;
    private static GeoModel renderedMesh;
    private static int worldHands;

    private FirstPersonBody() {}

    public static void beginFrame() {
        renderedPlayer = null;
        renderedMesh = null;
        worldHands = 0;
    }

    public static boolean canSubmit(LocalPlayer player) {
        var client = Minecraft.getInstance();
        if (!OpenYsmShowcase.isAvailable() || player != client.player || client.getCameraEntity() != player
                || !client.options.getCameraType().isFirstPerson() || player.isSpectator() || player.isInvisible()
                || player.isSleeping() || ShowcaseClient.isLocalVanilla() || GeneralConfig.DISABLE_SELF_MODEL.get()
                || FirstPersonCompat.isFirstPersonActive() || RealCameraCompat.isActive() || SWarfareCompat.isPlayerAiming(player)) return false;
        return PlayerCapability.get(player).filter(cap -> cap.isModelActive() && cap.isModelReady()).isPresent();
    }

    public static boolean usesWorldItem(AnimatedGeoModel model, InteractionHand hand, ItemStack stack) {
        if (GeneralConfig.DISABLE_SELF_HANDS.get() || stack.isEmpty() || stack.has(DataComponents.MAP_ID)) return false;
        var primary = hand == InteractionHand.MAIN_HAND ? model.rightHandBones() : model.leftHandBones();
        if (primary.isEmpty()) {
            var extra = hand == InteractionHand.MAIN_HAND ? model.leftHandChains() : model.rightHandChain();
            return extra.stream().anyMatch(locator -> !RenderUtils.isLocatorHidden(locator));
        }
        // The main mesh already contains any authored weapon. A visible grip still calls for the camera-space item.
        return RenderUtils.isLocatorHidden(primary);
    }

    public static void didSubmit(LocalPlayer player, AnimatedGeoModel model) {
        var mesh = model.getGeoModel();
        if (!mesh.hasSurfaceKind(GeoModel.CULLABLE) && !mesh.hasSurfaceKind(GeoModel.TWO_SIDED)) return;
        renderedPlayer = player;
        renderedMesh = mesh;
        for (InteractionHand hand : InteractionHand.values()) {
            if (usesWorldItem(model, hand, player.getItemInHand(hand))) worldHands |= 1 << hand.ordinal();
        }
    }

    public static boolean drewMesh(LocalPlayer player, GeoModel mesh) {
        return player == renderedPlayer && mesh == renderedMesh;
    }

    public static boolean ownsItem(AbstractClientPlayer player, InteractionHand hand, ItemStack stack) {
        // The camera pass can still carry the outgoing item during an equip transition.
        return player == renderedPlayer && !stack.isEmpty() && (worldHands & (1 << hand.ordinal())) != 0
                && ItemStack.isSameItemSameComponents(stack, player.getItemInHand(hand));
    }
}
