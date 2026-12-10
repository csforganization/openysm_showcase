package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.resource.YSMFolderDeserializer;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimationControllerFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimationFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawGeometry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Projects the supported MXC render targets into the existing model pipeline. */
final class MxcModelData {
    static final int MAX_BONE_NAME_BYTES = 1_024;

    private static final int MAX_GEOMETRY_ENTRIES = 64;
    private static final int MAX_ANIMATION_FILES = 32;
    private static final int MAX_CONTROLLER_FILES = 256;

    private final int[] remaining = new int[Limit.values().length];
    private final MxcAnimationData animationData;

    MxcModelData(MxcPrograms programs) {
        for (Limit limit : Limit.values()) {
            remaining[limit.ordinal()] = limit.max;
        }
        animationData = new MxcAnimationData(this, programs);
    }

    Body decode(byte[] payload, boolean player) throws IOException {
        MxcProto model = MxcProto.parse(payload);
        RawGeometry main = null;
        RawGeometry arm = null;
        Set<String> geometryNames = new HashSet<>();
        for (MxcProto entry : model.messages(1, MAX_GEOMETRY_ENTRIES)) {
            String name = mapKey(entry, geometryNames, "geometry");
            if (!entry.has(2)) throw invalid("missing geometry value for " + name);
            int type = player ? 1 : 3;
            if (player && name.equals("arm")) type = 2;
            RawGeometry geometry = MxcGeometryData.decode(entry.bytes(2, payload.length), type, this);
            if (name.equals("main")) main = geometry;
            if (name.equals("arm") && player) arm = geometry;
        }
        if (main == null || (player && arm == null)) {
            throw invalid(player ? "player requires main and arm geometry" : "attachment requires main geometry");
        }

        Set<String> slots = new HashSet<>();
        Map<String, RawAnimationFile> animations = new LinkedHashMap<>();
        for (MxcProto entry : model.messages(2, MAX_ANIMATION_FILES)) {
            String name = mapKey(entry, slots, "animation file");
            int type = YSMFolderDeserializer.getAnimTypeFromKey(name);
            if (type == 0 || (!player && !name.equals("main"))) {
                throw invalid("unsupported animation slot " + name);
            }
            String slot = YSMFolderDeserializer.getAnimKeyFromType(type);
            if (animations.containsKey(slot)) throw invalid("duplicate animation slot " + slot);
            animations.put(slot, animationData.animationFile(entry.requiredMessage(2), type));
        }

        Set<String> controllerNames = new HashSet<>();
        List<RawAnimationControllerFile> controllers = new ArrayList<>();
        for (MxcProto entry : model.messages(3, MAX_CONTROLLER_FILES)) {
            String name = mapKey(entry, controllerNames, "controller file");
            controllers.add(animationData.controllerFile(entry.requiredMessage(2), name));
        }
        return new Body(main, arm, animations, controllers);
    }

    private static String mapKey(MxcProto entry, Set<String> names, String kind) throws IOException {
        String name = entry.text(1, "");
        if (name.isEmpty()) throw invalid("empty " + kind + " key");
        if (!names.add(name)) throw invalid("duplicate " + kind + " key " + name);
        return name;
    }

    int remaining(Limit limit) {
        return remaining[limit.ordinal()];
    }

    void spend(Limit limit, int count) throws IOException {
        int next = remaining(limit) - count;
        if (next < 0) throw invalid("total " + limit.label + " limit exceeded");
        remaining[limit.ordinal()] = next;
    }

    List<MxcProto> read(MxcProto message, int field, Limit limit) throws IOException {
        List<MxcProto> values = message.messages(field, remaining(limit));
        spend(limit, values.size());
        return values;
    }

    static IOException invalid(String detail) {
        return new IOException("MXC model data: " + detail);
    }

    enum Limit {
        BONE("bone", 131_072), CUBE("cube", 131_072), FACE("face", 393_216),
        ANIMATION("animation", 8_192), TRACK("animated bone", 65_536), KEYFRAME("keyframe", 262_144),
        CONTROLLER("controller", 2_048), STATE("controller state", 8_192), EDGE("controller edge", 65_536),
        BLEND_POINT("blend point", 65_536), EVENT("event", 65_536);

        private final String label;
        private final int max;

        Limit(String label, int max) {
            this.label = label;
            this.max = max;
        }
    }

    record Body(RawGeometry main, RawGeometry arm, Map<String, RawAnimationFile> animations,
                List<RawAnimationControllerFile> controllers) {}
}
