package org.openysm.showcase.internal.compat.slashblade;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.internal.compat.slashblade.fabric.SlashBladeCompatImpl;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

public final class SlashBladeCompat {

    private SlashBladeCompat() {
    }

    public static boolean isLoaded() {
        return SlashBladeCompatImpl.isLoaded();
    }

    public static boolean isSlashBladeItem(ItemStack itemStack) {
        return SlashBladeCompatImpl.isSlashBladeItem(itemStack);
    }

    public static String getComboAnimName(AnimationEvent<? extends LivingAnimatable<?>> event) {
        return SlashBladeCompatImpl.getComboAnimName(event);
    }

    public static PlayState handleSlashBladeAnim(LivingEntity livingEntity, AnimationEvent<? extends LivingAnimatable<?>> event, String str, ILoopType loopType) {
        return SlashBladeCompatImpl.handleSlashBladeAnim(livingEntity, event, str, loopType);
    }

    public static void registerControllerFunctions(CtrlBinding ctrlBinding) {
        SlashBladeCompatImpl.registerControllerFunctions(ctrlBinding);
    }

    public static boolean hasNewApi() {
        return SlashBladeCompatImpl.hasNewApi();
    }
}
