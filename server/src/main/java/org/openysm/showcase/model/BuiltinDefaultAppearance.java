package org.openysm.showcase.model;

import com.google.gson.Gson;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.openysm.showcase.fabric.ShowcaseFabricIds;

/** Server-side definition of the client's preinstalled default, never an authored directory model. */
final class BuiltinDefaultAppearance {
    static final String ID = "default";
    private static final String RESOURCE = "META-INF/openysm-showcase/builtin-default.json";

    private BuiltinDefaultAppearance() {}

    static @Nullable String texture(String requested, boolean allowDefault) {
        var definition = DefinitionHolder.VALUE;
        if (allowDefault && requested.isEmpty()) return definition.preferred();
        return definition.textures().contains(requested) ? requested : null;
    }

    static String preferred() { return DefinitionHolder.VALUE.preferred(); }

    static String fingerprint() { return DefinitionHolder.VALUE.fingerprint(); }

    private record Definition(List<String> textures, String preferred, String fingerprint) {}

    private static final class DefinitionHolder {
        private static final Definition VALUE = read();

        private static Definition read() {
            var resource = ShowcaseFabricIds.container(ShowcaseFabricIds.SERVER).findPath(RESOURCE)
                    .orElseThrow(() -> new IllegalStateException("Missing server resource " + RESOURCE));
            try (var reader = Files.newBufferedReader(resource)) {
                var result = new Gson().fromJson(reader, Definition.class);
                if (result == null || result.textures() == null || !result.textures().contains(result.preferred())
                        || result.fingerprint() == null || !result.fingerprint().matches("[a-f0-9]{64}")) {
                    throw new IllegalStateException("Invalid server resource " + RESOURCE);
                }
                return result;
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot read server resource " + RESOURCE, failure);
            }
        }
    }
}
