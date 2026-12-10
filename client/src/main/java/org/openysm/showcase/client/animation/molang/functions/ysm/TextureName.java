package org.openysm.showcase.client.animation.molang.functions.ysm;

import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.variable.IValueEvaluator;
import net.minecraft.world.entity.LivingEntity;

public class TextureName implements IValueEvaluator<String, IContext<LivingEntity>> {
    @Override
    public String eval(IContext<LivingEntity> context) {
        AnimatableEntity<?> animatableEntity = context.geoInstance();
        if (animatableEntity instanceof LivingAnimatable<?> living) return living.getCurrentTextureName();
        return null;
    }
}