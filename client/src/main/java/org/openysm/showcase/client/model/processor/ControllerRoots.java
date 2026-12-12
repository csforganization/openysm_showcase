package org.openysm.showcase.client.model.processor;

import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import org.openysm.showcase.geckolib3.core.builder.AnimationController;

import java.util.Set;

public final class ControllerRoots {
    private ControllerRoots() {}

    static void excludeDeclaredChildren(Set<String> roots, Object2ReferenceMap<String, AnimationController> entries) {
        roots.removeIf(name -> isDeclaredChild(name, entries));
    }

    /** Only an explicit entry state owns a child. Both the parent and the entry suffix may contain dots. */
    public static boolean isDeclaredChild(String name, Object2ReferenceMap<String, AnimationController> entries) {
        if (!entries.containsKey(name)) return false;
        for (int dot = name.lastIndexOf('.'); dot > 0; dot = name.lastIndexOf('.', dot - 1)) {
            var parent = entries.get(name.substring(0, dot));
            if (parent == null) continue;
            String suffix = name.substring(dot + 1);
            for (var state : parent.getStates().values()) {
                if (suffix.equals(state.getSubName())) return true;
            }
        }
        return false;
    }
}
