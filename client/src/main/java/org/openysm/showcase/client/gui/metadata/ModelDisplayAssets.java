package org.openysm.showcase.client.gui.metadata;

import org.openysm.showcase.client.texture.OuterFileTexture;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

public class ModelDisplayAssets {
    private final String selectedTexture;

    private final Map<Integer, OuterFileTexture> authorAvatars;

    private final Map<String, AbstractTexture> guiTextures;

    public ModelDisplayAssets(String selectedTexture, Map<Integer, OuterFileTexture> authorAvatars, Map<String, AbstractTexture> guiTextures) {
        this.selectedTexture = selectedTexture;
        this.authorAvatars = authorAvatars;
        this.guiTextures = guiTextures;
    }

    public String getSelectedTexture() {
        return this.selectedTexture;
    }

    @Nullable
    public OuterFileTexture getAuthorAvatar(int authorIndex) {
        return this.authorAvatars.get(authorIndex);
    }

    @Nullable
    public AbstractTexture getGuiForeground() {
        return this.guiTextures.get("gui_foreground");
    }

    @Nullable
    public AbstractTexture getGuiBackground() {
        return this.guiTextures.get("gui_background");
    }
}
