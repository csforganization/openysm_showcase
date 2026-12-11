package org.openysm.showcase.geckolib3.geo.render.built;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel.BakedCube;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Drops small decorative cubes without changing the skeleton, UVs or surfaces of retained cubes. */
public final class CrowdMeshSimplifier {
    private static final int MIN_SAVED_QUADS = 16;
    private static final int MIN_SAVED_FRACTION_DENOMINATOR = 5;
    // A cube is detail only if its linear extent is at most 40% of a cube on the same bone/material.
    private static final float DETAIL_EXTENT_SQUARED = 0.16f;

    private CrowdMeshSimplifier() {}

    /** Run once off the render thread. Returns the original when there is little safe work to save. */
    public static GeoModel simplify(GeoModel full) {
        var bones = full.bakedBones();
        var replacements = new Int2ObjectOpenHashMap<List<BakedCube>>();
        var largest = new float[8];
        float[] extent = new float[0];
        byte[] material = new byte[0];
        long total = 0, removed = 0;
        for (int boneIndex = 0; boneIndex < bones.size(); boneIndex++) {
            var cubes = bones.get(boneIndex).cubes;
            if (cubes.size() <= 1) {
                if (!cubes.isEmpty()) total += cubes.getFirst().quads.size();
                continue;
            }
            if (extent.length < cubes.size()) {
                extent = new float[cubes.size()];
                material = new byte[cubes.size()];
            }
            Arrays.fill(largest, 0f);
            for (int i = 0; i < cubes.size(); i++) {
                BakedCube cube = cubes.get(i);
                total += cube.quads.size();
                int flags = cube.cullable ? 4 : 0;
                float xMin = Float.POSITIVE_INFINITY, yMin = xMin, zMin = xMin;
                float xMax = Float.NEGATIVE_INFINITY, yMax = xMax, zMax = xMax;
                for (var quad : cube.quads) {
                    flags |= quad.isTranslucent ? 2 : 1;
                    var positions = quad.positions;
                    for (int vertex = 0; vertex < 12; vertex += 3) {
                        float x = positions[vertex], y = positions[vertex + 1], z = positions[vertex + 2];
                        xMin = Math.min(xMin, x); yMin = Math.min(yMin, y); zMin = Math.min(zMin, z);
                        xMax = Math.max(xMax, x); yMax = Math.max(yMax, y); zMax = Math.max(zMax, z);
                    }
                }
                float dx = xMax - xMin, dy = yMax - yMin, dz = zMax - zMin;
                float size = dx * dx + dy * dy + dz * dz;
                extent[i] = size;
                material[i] = (byte) flags;
                if (Float.isFinite(size)) largest[flags] = Math.max(largest[flags], size);
            }
            ArrayList<BakedCube> kept = null;
            for (int i = 0; i < cubes.size(); i++) {
                BakedCube cube = cubes.get(i);
                float max = largest[material[i]];
                if (max > 0 && extent[i] < max * DETAIL_EXTENT_SQUARED) {
                    if (kept == null) kept = new ArrayList<>(cubes.subList(0, i));
                    removed += cube.quads.size();
                } else if (kept != null) {
                    kept.add(cube);
                }
            }
            if (kept != null) replacements.put(boneIndex, List.copyOf(kept));
        }
        return removed >= MIN_SAVED_QUADS && removed * MIN_SAVED_FRACTION_DENOMINATOR >= total
                ? full.geometrySubset(replacements::get) : full;
    }
}
