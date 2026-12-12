package org.openysm.showcase.client.model.processor;

import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMaps;
import org.openysm.showcase.geckolib3.core.builder.AnimationController;

import java.util.Set;

final class ControllerRoots {
    private ControllerRoots() {}

    /** A declared child is scheduled by its parent, even if a slot or event alias also matches its name. */
    static void excludeDeclaredChildren(Set<String> roots, Object2ReferenceMap<String, AnimationController> entries) {
        if (roots.isEmpty()) return;
        Object2ReferenceMaps.fastForEach(entries, entry -> {
            for (var state : entry.getValue().getStates().values()) {
                var subName = state.getSubName();
                if (subName == null) continue;
                String child = entry.getKey() + "." + subName;
                if (entries.containsKey(child)) roots.remove(child);
            }
        });
    }
}
