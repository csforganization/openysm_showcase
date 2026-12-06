package org.openysm.showcase.geckolib3.core.molang.builtin.query;

import org.openysm.showcase.internal.compat.cosmeticarmorreworked.CosmeticArmorHelper;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.util.MolangUtils;
import org.openysm.showcase.geckolib3.core.molang.funciton.entity.LivingEntityFunction;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import net.minecraft.world.entity.LivingEntity;

public class MaxDurability extends LivingEntityFunction {
    @Override
    public Object eval(ExecutionContext<IContext<LivingEntity>> context, ArgumentCollection arguments) {
        return CosmeticArmorHelper.getArmorItem(context.entity().entity(), MolangUtils.parseSlotType(context, arguments, 0)).getMaxDamage();
    }

    @Override
    public boolean validateArgumentSize(int size) {
        return size == 1;
    }
}