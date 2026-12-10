package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;

/** The verified Tsumugi build exposes a separate initializer event and renderer for maids. */
public final class MaidIntegration {
    public static final String MOD_ID = "touhou_little_maid";
    private static final String TESTED_VERSION = "1.0.24+mc26.2";
    private static final boolean SUPPORTED = FabricLoader.getInstance().getModContainer(MOD_ID)
            .map(mod -> TESTED_VERSION.equals(mod.getMetadata().getVersion().getFriendlyString()))
            .orElse(false);

    private MaidIntegration() {}

    public static boolean supported() { return SUPPORTED; }

    public static boolean isMaid(Entity entity) {
        if (!SUPPORTED || !(entity instanceof TamableAnimal)) return false;
        Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return MOD_ID.equals(id.getNamespace()) && "maid".equals(id.getPath());
    }
}
