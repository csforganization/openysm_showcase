package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.client.gui.button.FlatColorButton;
import java.util.List;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FlatColorButton.class)
public interface ModelMenuTooltipAccessor {
    @Accessor("tooltip")
    List<Component> showcase$getTooltip();
}
