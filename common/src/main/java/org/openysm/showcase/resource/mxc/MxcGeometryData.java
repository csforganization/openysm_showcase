package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.resource.pojo.RawYsmModel.RawBone;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawCube;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawFace;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawGeometry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.openysm.showcase.resource.mxc.MxcModelData.Limit.BONE;
import static org.openysm.showcase.resource.mxc.MxcModelData.Limit.CUBE;
import static org.openysm.showcase.resource.mxc.MxcModelData.Limit.FACE;
import static org.openysm.showcase.resource.mxc.MxcModelData.MAX_BONE_NAME_BYTES;
import static org.openysm.showcase.resource.mxc.MxcModelData.invalid;

final class MxcGeometryData {
    private static final int MAX_BONES_PER_GEOMETRY = 65_536;
    private static final int MAX_UV_COMPONENTS = 65_536;
    private static final int MAX_FACES_PER_CUBE = 6;
    private static final int QUAD_CORNERS = 4;
    private static final int MAX_POSITIONS = 8;

    private MxcGeometryData() {}

    static RawGeometry decode(byte[] payload, int type, MxcModelData budget) throws IOException {
        MxcProto model = MxcProto.parse(payload);
        RawGeometry geometry = new RawGeometry();
        geometry.modelType = type;
        geometry.visibleBoundsOffset = new float[0];
        MxcProto properties = model.message(2);
        if (properties != null) {
            geometry.textureHeight = properties.number(1, 0f);
            geometry.textureWidth = properties.number(2, 0f);
        }
        if (geometry.textureHeight == 0f) geometry.textureHeight = 64f;
        if (geometry.textureWidth == 0f) geometry.textureWidth = 64f;

        MxcProto cubes = MxcProto.parse(model.bytes(3, payload.length));
        List<MxcProto> rawCubes = budget.read(cubes, 1, CUBE);
        int nextCube = 0;
        Map<String, RawBone> byName = new HashMap<>();
        List<MxcProto> bones = model.messages(1, Math.min(MAX_BONES_PER_GEOMETRY, budget.remaining(BONE)));
        budget.spend(BONE, bones.size());
        for (MxcProto source : bones) {
            RawBone bone = new RawBone();
            bone.name = source.text(1, "", MAX_BONE_NAME_BYTES);
            String parent = source.text(2, "", MAX_BONE_NAME_BYTES);
            bone.parentName = parent.isEmpty() ? null : parent;
            if (byName.putIfAbsent(bone.name, bone) != null) throw invalid("duplicate bone " + bone.name);
            bone.pivot = triple(source, 3, "bone pivot");
            bone.rotation = triple(source, 4, "bone rotation");
            if (Integer.compareUnsigned(source.integer(5, 0), 1) > 0) throw invalid("invalid bone debug flag");
            int cubeCount = source.integer(6, 0);
            if (Integer.compareUnsigned(cubeCount, rawCubes.size() - nextCube) > 0) {
                throw invalid("bone cube counts exceed the geometry cube list");
            }
            int end = nextCube + cubeCount;
            for (; nextCube < end; nextCube++) {
                bone.cubes.add(cube(rawCubes.get(nextCube), budget));
            }
            geometry.bones.add(bone);
        }
        if (nextCube != rawCubes.size()) throw invalid("unassigned geometry cubes");
        validateParents(byName);
        return geometry;
    }

    private static float[] triple(MxcProto source, int field, String name) throws IOException {
        float[] values = source.floats(field, 3);
        if (values.length != 3) throw invalid(name + " must contain three components");
        return values;
    }

    private static RawCube cube(MxcProto source, MxcModelData budget) throws IOException {
        int faceCount = source.integer(1, 0);
        if (Integer.compareUnsigned(faceCount, MAX_FACES_PER_CUBE) > 0) throw invalid("invalid cube face count");
        budget.spend(FACE, faceCount);
        int corners = faceCount * QUAD_CORNERS;
        float[] positions = source.floats(2, MAX_POSITIONS * 3);
        int[] positionIndices = source.integers(3, corners);
        float[] uv = source.floats(4, MAX_UV_COMPONENTS);
        int[] uvIndices = source.integers(5, corners);
        float[] normals = source.floats(6, faceCount * 3);
        if (positions.length % 3 != 0 || uv.length % 2 != 0 || positionIndices.length != corners
                || uvIndices.length != corners || normals.length != faceCount * 3) {
            throw invalid("inconsistent cube positions, UVs, indices or normals");
        }

        RawCube cube = new RawCube();
        for (int faceIndex = 0; faceIndex < faceCount; faceIndex++) {
            RawFace face = new RawFace();
            System.arraycopy(normals, faceIndex * 3, face.normal, 0, 3);
            for (int corner = 0; corner < QUAD_CORNERS; corner++) {
                int index = faceIndex * QUAD_CORNERS + corner;
                int positionOffset = offset(positionIndices[index], positions.length, 3);
                int uvOffset = offset(uvIndices[index], uv.length, 2);
                System.arraycopy(positions, positionOffset, face.positions[corner], 0, 3);
                face.u[corner] = uv[uvOffset];
                face.v[corner] = uv[uvOffset + 1];
            }
            cube.faces.add(face);
        }
        return cube;
    }

    private static int offset(int index, int components, int stride) throws IOException {
        if (Integer.compareUnsigned(index, components / stride) >= 0) throw invalid("cube index out of bounds");
        return index * stride;
    }

    private static void validateParents(Map<String, RawBone> byName) throws IOException {
        // False marks a bone on the current path and true marks a checked path to a root.
        Map<String, Boolean> visited = new HashMap<>();
        List<String> chain = new ArrayList<>();
        for (String name : byName.keySet()) {
            String current = name;
            while (current != null) {
                Boolean complete = visited.putIfAbsent(current, false);
                if (Boolean.TRUE.equals(complete)) break;
                if (complete != null) throw invalid("cyclic bone hierarchy at " + current);
                RawBone bone = byName.get(current);
                if (bone == null) throw invalid("unknown parent bone " + current);
                chain.add(current);
                current = bone.parentName;
            }
            for (String member : chain) visited.put(member, true);
            chain.clear();
        }
    }
}
