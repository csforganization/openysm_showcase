package org.openysm.showcase.model;

import java.util.List;

/** Identity of the immutable models shipped with every Showcase installation. */
public final class BundledModels {
    private static final String PREFIX = "//openysm-builtin/";
    public static final List<String> PATHS = List.of(
            "misc/1_alex", "misc/2_steve", "misc/3_default_boy", "misc/4_default_controllers");

    private BundledModels() {}

    public static String key(String path) {
        return PREFIX + path;
    }

    public static boolean reserved(String id) {
        return id != null && id.startsWith(PREFIX);
    }

    public static boolean contains(String id) {
        return reserved(id) && PATHS.contains(path(id));
    }

    public static String path(String id) {
        return reserved(id) ? id.substring(PREFIX.length()) : id;
    }

    public static boolean usesPlayerSkin(String id) {
        return key("misc/1_alex").equals(id) || key("misc/2_steve").equals(id);
    }
}
