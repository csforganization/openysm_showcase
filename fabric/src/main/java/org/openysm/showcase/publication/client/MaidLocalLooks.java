package org.openysm.showcase.publication.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.publication.LookProtocol.Mode;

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
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Private per-maid choices, independent of the player's appearance preference. */
final class MaidLocalLooks {
    private static final Gson GSON = new Gson();
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_CHOICES = 2048;
    private static final Pattern BODY_HASH = Pattern.compile("[0-9a-f]{64}");
    private static final java.lang.reflect.Type PREFERENCES = new TypeToken<Map<UUID, Preference>>() {}.getType();

    record Choice(String model, String texture) {
        boolean valid() {
            return model != null && model.length() <= 160
                    && ClientModelCatalog.isDirectoryKey(ClientModelCatalog.displayPath(model))
                    && texture != null && texture.length() <= 128 && texture.indexOf('\0') < 0;
        }
    }

    record PublishedSource(String model, String sourceHash, String bodyHash) {
        boolean valid() {
            return new Choice(model, "").valid() && sourceHash != null && !sourceHash.isEmpty()
                    && sourceHash.length() <= 128 && sourceHash.indexOf('\0') < 0
                    && bodyHash != null && BODY_HASH.matcher(bodyHash).matches();
        }
    }

    /** Flat choice fields preserve the original JSON format and implicit LOCAL mode. */
    private record Preference(String model, String texture, Mode mode, PublishedSource publication) {
        Choice choice() {
            return model == null ? null : new Choice(model, texture);
        }

        boolean valid() {
            Choice choice = choice();
            return mode != Mode.PUBLIC && (choice != null ? choice.valid() : texture == null && (mode != null || publication != null));
        }
    }

    private final Path file;
    private final Map<UUID, Preference> choices = new HashMap<>();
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
        Preference preference = choices.get(maid);
        return preference == null ? null : preference.choice();
    }

    Mode mode(UUID maid) {
        load();
        Preference preference = choices.get(maid);
        if (preference == null || preference.mode() == null && preference.model() == null) return Mode.VANILLA;
        return preference.mode() == null ? Mode.LOCAL : preference.mode();
    }

    boolean setMode(UUID maid, Mode mode) {
        return set(maid, get(maid), mode);
    }

    boolean setChoice(UUID maid, Choice choice, boolean selectLocal) {
        load();
        Preference preference = choices.get(maid);
        Mode explicit = selectLocal ? Mode.LOCAL : preference == null ? null : preference.mode();
        return set(maid, choice, explicit);
    }

    boolean rememberChoice(UUID maid, Choice choice) {
        return set(maid, choice, mode(maid));
    }

    PublishedSource publishedSource(UUID maid) {
        load();
        Preference preference = choices.get(maid);
        return preference == null ? null : preference.publication();
    }

    boolean rememberPublication(UUID maid, PublishedSource publication) {
        if (!publication.valid()) return false;
        load();
        Preference previous = choices.get(maid);
        var next = previous == null ? new Preference(null, null, null, publication)
                : new Preference(previous.model(), previous.texture(), previous.mode(), publication);
        return save(maid, previous, next);
    }

    private boolean set(UUID maid, Choice choice, Mode mode) {
        load();
        Preference previous = choices.get(maid);
        PublishedSource publication = previous == null ? null : previous.publication();
        Preference next = choice == null && mode == null && publication == null ? null
                : new Preference(choice == null ? null : choice.model(), choice == null ? null : choice.texture(), mode, publication);
        return save(maid, previous, next);
    }

    private boolean save(UUID maid, Preference previous, Preference next) {
        if (Objects.equals(previous, next)) return true;
        if (file == null || next != null && (!next.valid() || previous == null && choices.size() >= MAX_CHOICES)) {
            return false;
        }
        replace(maid, next);
        Path temp = null;
        try {
            byte[] data = GSON.toJson(choices, PREFERENCES).getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_BYTES) return false;
            Files.createDirectories(file.getParent());
            temp = Files.createTempFile(file.getParent(), ".maid-", ".tmp");
            Files.write(temp, data);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            previous = next;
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

    private void replace(UUID maid, Preference choice) {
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
            Map<UUID, Preference> restored = GSON.fromJson(new String(data, StandardCharsets.UTF_8), PREFERENCES);
            if (restored != null && restored.size() <= MAX_CHOICES) restored.forEach((id, preference) -> {
                if (id == null || preference == null) return;
                PublishedSource publication = preference.publication();
                Preference restoredPreference = publication != null && !publication.valid()
                        ? new Preference(preference.model(), preference.texture(), preference.mode(), null) : preference;
                if (restoredPreference.valid()) choices.put(id, restoredPreference);
            });
        } catch (IOException | JsonParseException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not load local maid appearances", failure);
        }
    }
}
