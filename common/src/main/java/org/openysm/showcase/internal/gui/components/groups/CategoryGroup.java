package org.openysm.showcase.internal.gui.components.groups;

import net.minecraft.network.chat.Component;
import org.openysm.showcase.internal.gui.OptionGroup;

public class CategoryGroup extends OptionGroup {
    private final String catKey;

    public CategoryGroup(String catKey) {
        super("animation_category." + catKey);
        this.catKey = catKey;
    }

    @Override
    public Component getTitle() {
        String key = "gui.openysm_showcase.animation.category." + catKey;
        if (net.minecraft.locale.Language.getInstance().has(key)) return Component.translatable(key);
        return Component.literal(catKey);
    }
}
