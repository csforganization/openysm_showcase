package org.openysm.showcase.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.model.ModelStoragePaths;
import org.openysm.showcase.model.ModelCatalogScanner;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.model.format.ServerPackInfo;
import org.openysm.showcase.internal.security.YsmCrypt;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Environment(EnvType.CLIENT)
final class LocalModelReload {
    private static final Path CACHE = ModelStoragePaths.LOCAL_PICKER;
    private static final int KEY_BYTES = 56;

    record Entry(Path body, ServerModelData model) {}
    record Snapshot(byte[] key, Map<String, Entry> models, Map<String, ServerPackInfo> packs,
                    int failures) {}

    private LocalModelReload() {}

    /** Serialize access to the private cache even when the user changes connections during a scan. */
    static synchronized Snapshot scan(boolean recheckContent, Set<Path> bodiesInUse) throws Exception {
        Path keyPath = ModelStoragePaths.LOCAL_PICKER_KEY;
        if (Files.isSymbolicLink(CACHE)) throw new IOException("Local model cache is a symbolic link");
        if (Files.notExists(keyPath, LinkOption.NOFOLLOW_LINKS)) {
            byte[] key = new byte[KEY_BYTES];
            new SecureRandom().nextBytes(key);
            Files.createDirectories(keyPath.getParent());
            Files.write(keyPath, key, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
        byte[] key;
        try (var input = Files.newInputStream(keyPath, LinkOption.NOFOLLOW_LINKS)) {
            key = input.readNBytes(KEY_BYTES + 1);
        }
        if (key.length != KEY_BYTES) throw new IOException("Invalid local model cache key length");

        var result = ModelCatalogScanner.scanLocalModels(key, recheckContent, GeneralConfig.modelLoadingBudgetBytes());
        var models = new HashMap<String, Entry>();
        var retained = new HashSet<>(bodiesInUse);
        for (var model : result.models().entrySet()) {
            String id = model.getKey();
            if ("default".equals(id) || !ClientModelCatalog.isDirectoryKey(id)) continue;
            long[] hashes = YsmCrypt.calculateModelHashes(model.getValue().getLoadedModelData().getModelHash(), key);
            Path body = CACHE.resolve(String.format("%016x%016x", hashes[0], hashes[1]));
            models.put(BundledModels.contains(id) ? id : ClientModelCatalog.localKey(id), new Entry(body, model.getValue()));
            retained.add(body);
        }
        if (result.failures() == 0 && Files.isDirectory(CACHE, LinkOption.NOFOLLOW_LINKS)) {
            try (var paths = Files.list(CACHE)) {
                for (Path path : paths.filter(file -> file.getFileName().toString().matches("[0-9a-f]{32}")).toList()) {
                    if (!retained.contains(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(path);
                }
            } catch (IOException e) {
                OpenYsmShowcase.LOGGER.warn("[YSM] Could not prune unused local model cache bodies", e);
            }
        }
        return new Snapshot(key, Map.copyOf(models), result.packs(), result.failures());
    }
}
