package org.openysm.showcase.client.gui.button;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class ConfigCheckBoxForge {
    private ConfigCheckBoxForge() {}

    public static Checkbox create(int x, int y, String key, ModConfigSpec.BooleanValue value) {
        return Checkbox.builder(Component.translatable("gui.openysm_showcase.config." + key), Minecraft.getInstance().font)
                .pos(x, y).maxWidth(400).selected(value.get())
                .onValueChange((widget, checked) -> value.set(checked)).build();
    }
}
