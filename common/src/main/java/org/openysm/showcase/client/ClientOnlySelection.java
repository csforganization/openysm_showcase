package org.openysm.showcase.client;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.model.ServerModelManager;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

@Environment(EnvType.CLIENT)
public final class ClientOnlySelection {

    private static final Path FILE = ServerModelManager.FOLDER.resolve("client_selection.json");
    private static final Gson GSON = new Gson();

    private static volatile String modelId;
    private static volatile String textureId;
    private static volatile boolean loaded;

    private ClientOnlySelection() {
    }

    public static synchronized void save(String model, String texture) {
        String localPath = ClientModelManager.localShowcaseLabel(model);
        String savedModel = localPath == null ? model : ClientModelCatalog.localKey(localPath);
        modelId = savedModel;
        textureId = texture;
        loaded = true;
        try {
            Files.createDirectories(FILE.getParent());
            JsonObject json = new JsonObject();
            json.addProperty("model_id", savedModel);
            json.addProperty("texture_id", texture);
            Files.write(FILE, GSON.toJson(json).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("[YSM] Failed to save client-only model selection", e);
        }
    }

    private static void load() {
        if (loaded) return;
        loadFromDisk();
    }

    private static synchronized void loadFromDisk() {
        if (loaded) return;
        loaded = true;
        try {
            if (!Files.exists(FILE)) return;
            JsonObject json = GSON.fromJson(new String(Files.readAllBytes(FILE), StandardCharsets.UTF_8), JsonObject.class);
            if (json == null) return;
            if (json.has("model_id")) modelId = json.get("model_id").getAsString();
            if (json.has("texture_id")) textureId = json.get("texture_id").getAsString();
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("[YSM] Failed to read client-only model selection", e);
        }
    }

    public static String getModelId() {
        load();
        return modelId;
    }

    public static String resolveLocalModelId(boolean separated) {
        return ClientModelCatalog.resolveLocalPreference(getModelId(), separated, id ->
                ClientModelManager.hasLocalShowcaseSource(id)
                        || BundledModels.contains(id) && ClientModelManager.getModelAssemblyMap().containsKey(id));
    }

    public static String getTextureId() {
        load();
        return textureId;
    }

    public static boolean hasSelection() {
        load();
        return modelId != null && textureId != null;
    }
}
