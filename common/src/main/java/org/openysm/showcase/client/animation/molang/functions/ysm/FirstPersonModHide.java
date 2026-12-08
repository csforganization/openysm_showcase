package org.openysm.showcase.client.animation.molang.functions.ysm;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.renderer.FirstPersonBody;
import org.openysm.showcase.internal.compat.firstperson.FirstPersonCompat;
import net.minecraft.client.player.LocalPlayer;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.variable.IValueEvaluator;
import org.openysm.showcase.util.CameraUtil;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.player.Player;

public class FirstPersonModHide implements IValueEvaluator<Boolean, IContext<Player>> {
    @Override
    public Boolean eval(IContext<Player> ctx) {
        if (ctx.geoInstance() instanceof PlayerCapability && ctx.entity() instanceof LocalPlayer player
                && !CameraUtil.isThirdPerson(ctx) && FirstPersonBody.canSubmit(player)) return true;
        if (!ctx.animationEvent().isFirstPerson() && FirstPersonCompat.isLoaded() && CameraUtil.getCameraType(ctx) == CameraType.FIRST_PERSON.ordinal()) {
            return FirstPersonCompat.shouldHideHead();
        }
        return false;
    }
}