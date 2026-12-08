package org.openysm.showcase.model;

import net.fabricmc.loader.api.FabricLoader;
import org.openysm.showcase.OpenYsmShowcase;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.WRITE;

/** Game-directory paths. World storage is owned separately by the server. */
public final class ModelStoragePaths {
    public static final Path ROOT = FabricLoader.getInstance().getConfigDir().resolve(OpenYsmShowcase.MOD_ID);
    public static final Path PREFERENCES = ROOT.resolve("preferences");
    public static final Path CLIENT_SELECTION = PREFERENCES.resolve("client_selection.json");
    public static final Path SERVER_APPEARANCES = PREFERENCES.resolve("server-appearances");
    public static final Path MAID_APPEARANCES = PREFERENCES.resolve("maid-appearances");
    public static final Path KEYS = ROOT.resolve("keys");
    public static final Path LOCAL_PICKER_KEY = KEYS.resolve("local-picker/key");
    public static final Path SERVER_INDEX = KEYS.resolve("server_index");
    public static final Path SHOWCASE_CACHE_KEY = KEYS.resolve("showcase-cache.key");
    public static final Path CACHE = ROOT.resolve("cache");
    public static final Path LOCAL_PICKER = CACHE.resolve("local-picker");
    public static final Path SERVER = CACHE.resolve("server");
    public static final Path SERVER_CATALOG = CACHE.resolve("server_catalog.json");
    public static final Path CLIENT = CACHE.resolve("client");
    public static final Path SHOWCASE_CLIENT = CACHE.resolve("showcase-client");

    private ModelStoragePaths() {}

    /** Move only known persistent objects, before any reader or writer opens them. */
    public static synchronized void migrateClient() {
        migrateClientPath(ROOT.resolve("client_selection.json"), CLIENT_SELECTION, false);
        migrateClientPath(ROOT.resolve("server-appearances"), SERVER_APPEARANCES, true);
        migrateClientPath(ROOT.resolve("maid-appearances"), MAID_APPEARANCES, true);
        migrateClientPath(LOCAL_PICKER.resolve("key"), LOCAL_PICKER_KEY, false);
        migrateClientPath(ROOT.resolve("showcase-cache.key"), SHOWCASE_CACHE_KEY, false);
    }

    private static void migrateClientPath(Path source, Path target, boolean directory) {
        try {
            if (directory) movePreferences(source, target);
            else moveFile(source, target);
        } catch (IOException | UncheckedIOException failure) {
            OpenYsmShowcase.LOGGER.warn("Could not migrate client storage {} to {}. Legacy data was retained.", source, target, failure);
        }
    }

    public static synchronized void migrateServer() throws IOException {
        moveFile(CACHE.resolve("server_index"), SERVER_INDEX);
    }

    private static void movePreferences(Path source, Path target) throws IOException {
        if (!Files.isDirectory(source, NOFOLLOW_LINKS)) return;
        if (Files.notExists(target, NOFOLLOW_LINKS)) {
            ensureMigrationParent(target.getParent());
            try {
                if (Files.notExists(target, NOFOLLOW_LINKS)) {
                    Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
                    return;
                }
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.createDirectories(target);
            } catch (FileAlreadyExistsException conflict) {
                // Merge recognized choices if another writer created the target directory.
            }
        }
        if (!Files.isDirectory(target, NOFOLLOW_LINKS)) {
            warnConflict(source, target);
            return;
        }
        // A partially migrated directory or downgrade may leave both directories present.
        // Move only generated JSON names; keep unknown files and both sides of any conflict.
        try (var files = Files.list(source)) {
            for (Path file : files.toList()) {
                if (file.getFileName().toString().matches("[0-9a-f]{64}\\.json")) {
                    moveFile(file, target.resolve(file.getFileName()));
                }
            }
        }
    }

    private static void moveFile(Path source, Path target) throws IOException {
        if (hasLinkedParent(source.getParent()) || !Files.isRegularFile(source, NOFOLLOW_LINKS)) return;
        if (!Files.notExists(target, NOFOLLOW_LINKS)) {
            warnConflict(source, target);
            return;
        }
        ensureMigrationParent(target.getParent());
        // Linking atomically publishes all bytes and cannot overwrite a destination created
        // after the precheck. If interrupted before unlink, both names retain the exact file.
        try {
            Files.createLink(target, source);
        } catch (FileAlreadyExistsException conflict) {
            warnConflict(source, target);
            return;
        } catch (FileSystemException | UnsupportedOperationException cannotLink) {
            try {
                copyAndPublish(source, target);
                return;
            } catch (IOException failure) {
                failure.addSuppressed(cannotLink);
                throw failure;
            }
        }
        Files.delete(source);
    }

    private static void copyAndPublish(Path source, Path target) throws IOException {
        // Some launcher filesystems support same-directory rename but disallow hard links.
        // Stage beside the destination so final publication never needs a cross-volume copy.
        Path staged = Files.createTempFile(target.getParent(), ".storage-migration-", ".tmp");
        try {
            try (var output = FileChannel.open(staged, WRITE, NOFOLLOW_LINKS)) {
                Files.copy(source, Channels.newOutputStream(output));
                output.force(true);
            }
            if (Files.mismatch(source, staged) != -1) throw new IOException("Legacy storage changed during migration: " + source);
            try {
                Files.move(staged, target);
            } catch (FileAlreadyExistsException conflict) {
                warnConflict(source, target);
                return;
            }
            if (Files.mismatch(source, target) == -1) Files.delete(source);
            else warnConflict(source, target);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static void ensureMigrationParent(Path path) throws IOException {
        if (hasLinkedParent(path)) throw new IOException("Storage migration parent is a symbolic link: " + path);
        Files.createDirectories(path);
    }

    private static boolean hasLinkedParent(Path path) {
        for (Path part = path; !part.equals(ROOT); part = part.getParent()) {
            if (Files.isSymbolicLink(part)) return true;
        }
        return false;
    }

    private static void warnConflict(Path source, Path target) {
        OpenYsmShowcase.LOGGER.warn("Keeping legacy storage {} because {} already exists", source, target);
    }
}
