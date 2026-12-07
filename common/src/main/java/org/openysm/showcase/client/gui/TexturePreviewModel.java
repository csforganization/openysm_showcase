package org.openysm.showcase.client.gui;

import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.model.ModelAssembly;

/** Allows a texture picker to borrow the owner's current published model. */
public final class TexturePreviewModel {
    private final String modelId;
    private final ModelAssembly assembly;
    private final @Nullable PlayerCapability runtimeOwner;

    public TexturePreviewModel(String modelId, ModelAssembly assembly) {
        this.modelId = modelId;
        this.assembly = assembly;
        var player = Minecraft.getInstance().player;
        runtimeOwner = player == null ? null : PlayerCapability.get(player).filter(this::matchesRuntime).orElse(null);
    }

    public boolean isAvailable() {
        return runtimeOwner == null || runtimeOwner.getEntity() == Minecraft.getInstance().player && matchesRuntime(runtimeOwner);
    }

    public void bind(PlayerPreviewEntity preview, String texture) {
        if (runtimeOwner == null) {
            preview.initModelWithTexture(modelId, texture);
        } else {
            preview.initTransientWithTexture(modelId, assembly, texture);
        }
    }

    private boolean matchesRuntime(PlayerCapability capability) {
        return capability.hasTransientModel() && capability.getModelAssembly() == assembly
                && modelId.equals(capability.getModelId());
    }
}
