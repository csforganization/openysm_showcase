package org.openysm.showcase.publication.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.model.ServerModelManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Private per-maid choices, independent of the player's appearance preference. */
final class MaidLocalLooks {
    private static final Gson GSON = new Gson();
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_CHOICES = 2048;
    private static final java.lang.reflect.Type CHOICES = new TypeToken<Map<UUID, Choice>>() {}.getType();

    record Choice(String model, String texture) {
        boolean valid() {
            return model != null && model.length() <= 160
                    && ClientModelCatalog.isDirectoryKey(ClientModelCatalog.displayPath(model))
                    && texture != null && texture.length() <= 128 && texture.indexOf('\0') < 0;
        }
    }

    private final Path file;
    private final Map<UUID, Choice> choices = new HashMap<>();
    private boolean read;

    MaidLocalLooks(String scope, UUID account) {
        if (scope == null) {
            file = null;
            return;
        }
        try {
            byte[] key = MessageDigest.getInstance("SHA-256").digest((account + "\n" + scope).getBytes(StandardCharsets.UTF_8));
            file = ServerModelManager.FOLDER.resolve("maid-appearances").resolve(HexFormat.of().formatHex(key) + ".json");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    Choice get(UUID maid) {
        load();
        return choices.get(maid);
    }

    boolean set(UUID maid, Choice choice) {
        load();
        Choice previous = choices.get(maid);
        if (java.util.Objects.equals(previous, choice)) return true;
        if (file == null || choice != null && (!choice.valid() || previous == null && choices.size() >= MAX_CHOICES)) {
            return false;
        }
        replace(maid, choice);
        Path temp = null;
        try {
            byte[] data = GSON.toJson(choices, CHOICES).getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_BYTES) return false;
            Files.createDirectories(file.getParent());
            temp = Files.createTempFile(file.getParent(), ".maid-", ".tmp");
            Files.write(temp, data);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            previous = choice;
            return true;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not save local maid appearance", failure);
            return false;
        } finally {
            replace(maid, previous);
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException failure) {
                    OpenYsmShowcase.LOGGER.debug("[Showcase] Could not remove local maid appearance staging file", failure);
                }
            }
        }
    }

    private void replace(UUID maid, Choice choice) {
        if (choice == null) choices.remove(maid);
        else choices.put(maid, choice);
    }

    private void load() {
        if (read) return;
        read = true;
        if (file == null || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        try (var source = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] data = source.readNBytes(MAX_BYTES + 1);
            if (data.length > MAX_BYTES) return;
            Map<UUID, Choice> restored = GSON.fromJson(new String(data, StandardCharsets.UTF_8), CHOICES);
            if (restored != null && restored.size() <= MAX_CHOICES) restored.forEach((id, choice) -> {
                if (id != null && choice != null && choice.valid()) choices.put(id, choice);
            });
        } catch (IOException | JsonParseException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not load local maid appearances", failure);
        }
    }
}
