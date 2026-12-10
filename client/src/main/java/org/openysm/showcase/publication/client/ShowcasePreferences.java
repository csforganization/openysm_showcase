package org.openysm.showcase.publication.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** A client's last explicit choice for one negotiated server and player. */
final class ShowcasePreferences {
    private static final Logger LOGGER = LoggerFactory.getLogger(ShowcasePreferences.class);
    private static final int MAX_BYTES = 8192;
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");
    private static final Gson GSON = new Gson();

    record Choice(String model, String texture, String packageHash, String sourceHash) {
        boolean custom() { return !packageHash.isEmpty(); }

        private boolean valid() {
            return ClientModelCatalog.isDirectoryKey(model) && model.length() <= 128
                    && texture != null && texture.length() <= 128 && texture.indexOf('\0') < 0
                    && packageHash != null && (packageHash.isEmpty() || SHA256.matcher(packageHash).matches())
                    && (sourceHash == null || custom() && !sourceHash.isBlank() && sourceHash.length() <= 128);
        }
    }

    record Preference(Mode mode, Choice choice) {
        private boolean valid() {
            return mode != null && (choice == null || choice.valid()
                    && (mode == Mode.PUBLIC || mode == Mode.LOCAL && !choice.custom()));
        }
    }

    private final Path file;

    ShowcasePreferences(Path directory, String serverScope, UUID account, UUID player) {
        // Neither a server's address nor any string from a remote peer becomes a path component.
        try {
            byte[] key = (account + "\n" + player + "\n" + serverScope).getBytes(StandardCharsets.UTF_8);
            file = directory.resolve(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key)) + ".json");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    Preference read() {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) return null;
            Preference preference = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), Preference.class);
            return preference != null && preference.valid() ? preference : null;
        } catch (NoSuchFileException ignored) {
            return null;
        } catch (IOException | JsonParseException failure) {
            LOGGER.warn("Could not load the saved Showcase appearance", failure);
            return null;
        }
    }

    void write(Preference preference) {
        if (!preference.valid()) return;
        Path temp = null;
        try {
            byte[] data = GSON.toJson(preference).getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_BYTES) return;
            Files.createDirectories(file.getParent());
            temp = Files.createTempFile(file.getParent(), ".appearance-", ".tmp");
            Files.write(temp, data);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                // Some Android-backed storage supports only a regular same-directory replacement.
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException failure) {
            LOGGER.warn("Could not save the Showcase appearance", failure);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException failure) {
                    LOGGER.debug("Could not remove an appearance preference temporary file", failure);
                }
            }
        }
    }
}
