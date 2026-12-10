package org.openysm.showcase.internal.gui.components.groups;

import net.minecraft.network.chat.Component;

public final class TextureGroup extends CategoryGroup {
    public TextureGroup() {
        super("_textures");
    }

    @Override
    public Component getTitle() {
        String key = "gui.openysm_showcase.animation.category._textures";
        if (net.minecraft.locale.Language.getInstance().has(key)) return Component.translatable(key);
        return Component.literal("Textures");
    }
}
