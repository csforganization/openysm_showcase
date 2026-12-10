package org.openysm.showcase.model;

import org.openysm.showcase.model.format.ServerModelData;
import com.google.common.collect.ImmutableMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMaps;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

public class ModelLoadResult {
    private final boolean success;
    private final @Nullable Component errorMessage;
    private final Map<String, ServerModelData> modelDefinitions;

    public ModelLoadResult(boolean success, @Nullable Object errorMessage, Map<String, ServerModelData> models) {
        this.success = success;
        this.errorMessage = (Component) errorMessage;
        this.modelDefinitions = models == null ? Object2ReferenceMaps.emptyMap() : ImmutableMap.copyOf(models);
    }

    public boolean isSuccess() { return success; }

    public @Nullable Component getErrorMessage() { return errorMessage; }

    public Map<String, ServerModelData> getModelDefinitions() { return modelDefinitions; }
}
