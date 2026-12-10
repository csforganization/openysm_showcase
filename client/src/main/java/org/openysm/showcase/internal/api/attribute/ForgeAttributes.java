package org.openysm.showcase.internal.api.attribute;

import org.openysm.showcase.internal.api.attribute.fabric.ForgeAttributesImpl;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import org.jetbrains.annotations.Nullable;

public final class ForgeAttributes {

    private ForgeAttributes() {
    }

    @Nullable
    public static Attribute blockReach() {
        return ForgeAttributesImpl.blockReach();
    }

    @Nullable
    public static Attribute entityReach() {
        return ForgeAttributesImpl.entityReach();
    }

    @Nullable
    public static Attribute swimSpeed() {
        return ForgeAttributesImpl.swimSpeed();
    }

    @Nullable
    public static Attribute entityGravity() {
        return ForgeAttributesImpl.entityGravity();
    }

    @Nullable
    public static Attribute stepHeightAddition() {
        return ForgeAttributesImpl.stepHeightAddition();
    }

    @Nullable
    public static Attribute nametagDistance() {
        return ForgeAttributesImpl.nametagDistance();
    }

    public static double getValue(LivingEntity entity, @Nullable Attribute attribute, double defaultValue) {
        if (attribute == null) {
            return defaultValue;
        }
        return entity.getAttributeValue(BuiltInRegistries.ATTRIBUTE.wrapAsHolder(attribute));
    }
}
