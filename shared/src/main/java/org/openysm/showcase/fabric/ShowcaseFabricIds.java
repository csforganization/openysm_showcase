package org.openysm.showcase.fabric;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

/** Fabric distribution identities; resource and protocol identifiers keep their original namespace. */
public final class ShowcaseFabricIds {
    public static final String CLIENT = "openysm_showcase_client";
    public static final String SERVER = "openysm_showcase_server";
    public static final String CORE = "openysm_showcase_core";
    static final String DEVELOPMENT = "openysm_showcase";

    private ShowcaseFabricIds() {}

    public static ModContainer container(String id) {
        var loader = FabricLoader.getInstance();
        // The root Loom JAR is an internal regression fixture. Release packages never provide this ID.
        return loader.getModContainer(id).or(() -> loader.getModContainer(DEVELOPMENT)).orElseThrow();
    }
}
