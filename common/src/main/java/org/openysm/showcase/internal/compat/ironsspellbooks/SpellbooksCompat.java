package org.openysm.showcase.internal.compat.ironsspellbooks;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.internal.compat.ironsspellbooks.fabric.SpellbooksCompatImpl;
import net.minecraft.world.entity.LivingEntity;

public final class SpellbooksCompat {

    private SpellbooksCompat() {
    }

    public static boolean isLoaded() {
        return SpellbooksCompatImpl.isLoaded();
    }

    public static void registerBindings(CtrlBinding binding) {
        SpellbooksCompatImpl.registerBindings(binding);
    }

    public static PlayState resolvePlayState(AnimationEvent<LivingAnimatable<?>> event, LivingEntity entity) {
        return SpellbooksCompatImpl.resolvePlayState(event, entity);
    }
}
