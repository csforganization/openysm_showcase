package org.openysm.showcase.client;

import org.openysm.showcase.model.BundledModels;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Picker identities and their projection onto the authored directory tree. */
public final class ClientModelCatalog {
    // NUL is not a filesystem path character. Reject it in directory ids received from the server.
    private static final String LOCAL_PREFIX = "\0local:";
    private static final String DIRECTORY_FAVORITE_PREFIX = "\0directory:";
    private static final String LEGACY_LOCAL_PREFIX = "local/";

    private ClientModelCatalog() {}

    public static String localKey(String authoredPath) {
        return LOCAL_PREFIX + authoredPath;
    }

    public static boolean isLocalKey(String id) {
        return id != null && id.startsWith(LOCAL_PREFIX);
    }

    public static boolean isDirectoryKey(String id) {
        return id != null && !id.isEmpty() && id.indexOf('\0') < 0;
    }

    public static String builtinKey(String authoredPath) {
        return BundledModels.key(authoredPath);
    }

    public static String displayPath(String id) {
        if (isLocalKey(id)) return id.substring(LOCAL_PREFIX.length());
        return BundledModels.contains(id) ? BundledModels.path(id) : id;
    }

    public static String parentFolder(String id) {
        String path = displayPath(id);
        return path.substring(0, path.lastIndexOf('/') + 1);
    }

    public static boolean isDirectModel(String folder, String id) {
        return parentFolder(id).equals(folder);
    }

    static String resolveLocalPreference(String saved, boolean separated, Predicate<String> hasLocal) {
        if (saved == null || saved.isEmpty()) return null;
        if (BundledModels.contains(saved)) return hasLocal.test(saved) ? saved : null;
        String path = displayPath(saved);
        if (!isDirectoryKey(path)) return null;
        if (!isLocalKey(saved) && saved.startsWith(LEGACY_LOCAL_PREFIX)) {
            String legacyPath = saved.substring(LEGACY_LOCAL_PREFIX.length());
            // 1.0.0 reserved local/ in remote catalogs. In integrated worlds it was an ordinary path.
            if (separated && hasLocal.test(localKey(legacyPath))) return localKey(legacyPath);
            if (!hasLocal.test(separated ? localKey(path) : path)
                    && (!separated || BundledModels.PATHS.contains(legacyPath))) path = legacyPath;
        }
        String key = separated ? localKey(path) : path;
        if (hasLocal.test(key)) return key;
        String builtin = builtinKey(path);
        return BundledModels.contains(builtin) && hasLocal.test(builtin) ? builtin : null;
    }

    public static String favoriteKey(String id, boolean serverDirectory) {
        // 1.0.0 never exposed these server entries. Reserve the bare old key for local bookmark reads.
        return serverDirectory && id.startsWith(LEGACY_LOCAL_PREFIX) ? DIRECTORY_FAVORITE_PREFIX + id : id;
    }

    public static String legacyLocalFavoriteKey(String id) {
        return isLocalKey(id) ? LEGACY_LOCAL_PREFIX + displayPath(id) : null;
    }

    /** Legacy local and directory bookmarks are only aliases if no authored card owns the old identity. */
    public static List<String> legacyBundledFavorites(String id, Predicate<String> containsCard) {
        if (!BundledModels.contains(id)) return List.of();
        String path = BundledModels.path(id);
        List<String> aliases = new ArrayList<>(3);
        if (!containsCard.test(path)) aliases.add(path);
        if (!containsCard.test(localKey(path))) {
            aliases.add(localKey(path));
            aliases.add(LEGACY_LOCAL_PREFIX + path);
        }
        return aliases;
    }

    public static boolean isFavorite(String id, boolean serverDirectory, Predicate<String> containsKey) {
        if (containsKey.test(favoriteKey(id, serverDirectory))) return true;
        String legacy = legacyLocalFavoriteKey(id);
        return legacy != null && containsKey.test(legacy);
    }
}
