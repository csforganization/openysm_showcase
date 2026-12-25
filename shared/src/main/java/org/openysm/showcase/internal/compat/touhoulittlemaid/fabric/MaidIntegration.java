package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;

/** Loader identity is independent of the registry namespace retained in Liequan worlds. */
public final class MaidIntegration {
    public static final String FABRIC_ID = "touhoulittlemaid-liequan";
    public static final String NAMESPACE = "touhou_little_maid";
    private static final boolean SUPPORTED = FabricLoader.getInstance().getModContainer(FABRIC_ID)
            .flatMap(mod -> mod.findPath("com/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid.class"))
            .isPresent();

    private MaidIntegration() {}

    public static boolean supported() { return SUPPORTED; }

    public static boolean isMaid(Entity entity) {
        if (!SUPPORTED || !(entity instanceof TamableAnimal)) return false;
        Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return NAMESPACE.equals(id.getNamespace()) && "maid".equals(id.getPath());
    }
}
