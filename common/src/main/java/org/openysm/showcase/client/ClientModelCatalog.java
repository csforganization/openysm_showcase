package org.openysm.showcase.client;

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

    public static String displayPath(String id) {
        return isLocalKey(id) ? id.substring(LOCAL_PREFIX.length()) : id;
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
        String path = displayPath(saved);
        if (!isDirectoryKey(path)) return null;
        if (!isLocalKey(saved) && saved.startsWith(LEGACY_LOCAL_PREFIX)) {
            String legacyPath = saved.substring(LEGACY_LOCAL_PREFIX.length());
            // 1.0.0 reserved local/ in remote catalogs. In integrated worlds it was an ordinary path.
            if (separated && hasLocal.test(localKey(legacyPath))) return localKey(legacyPath);
            if (!separated && !hasLocal.test(path)) path = legacyPath;
        }
        String key = separated ? localKey(path) : path;
        return hasLocal.test(key) ? key : null;
    }

    public static String favoriteKey(String id, boolean serverDirectory) {
        // 1.0.0 never exposed these server entries. Reserve the bare old key for local bookmark reads.
        return serverDirectory && id.startsWith(LEGACY_LOCAL_PREFIX) ? DIRECTORY_FAVORITE_PREFIX + id : id;
    }

    public static String legacyLocalFavoriteKey(String id) {
        return isLocalKey(id) ? LEGACY_LOCAL_PREFIX + displayPath(id) : null;
    }

    public static boolean isFavorite(String id, boolean serverDirectory, Predicate<String> containsKey) {
        if (containsKey.test(favoriteKey(id, serverDirectory))) return true;
        String legacy = legacyLocalFavoriteKey(id);
        return legacy != null && containsKey.test(legacy);
    }
}
