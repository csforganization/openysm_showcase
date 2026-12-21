package org.openysm.showcase.geckolib3.geo.render.built;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.openysm.showcase.config.LodStrength;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel.BakedCube;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/** Drops small decorative cubes without changing the skeleton, UVs or surfaces of retained cubes. */
public final class CrowdMeshSimplifier {
    private static final int MIN_SAVED_QUADS = 16;
    private static final int MIN_SAVED_FRACTION_DENOMINATOR = 5;
    // A cube is detail only if its linear extent is at most 40% of a cube on the same bone/material.
    private static final float DETAIL_EXTENT_SQUARED = 0.16f;

    private CrowdMeshSimplifier() {}

    /** Only on the geometry worker. Higher levels select nested subsets of the quality mesh. */
    public static GeoModel simplify(GeoModel full, LodStrength strength) {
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
        if (removed < MIN_SAVED_QUADS || removed * MIN_SAVED_FRACTION_DENOMINATOR < total) {
            replacements.clear();
            removed = 0;
        }
        if (strength != LodStrength.QUALITY) {
            reduceToBudget(full, replacements, (int) (total - removed), strength.meshPercent);
        }
        if (replacements.isEmpty()) return full;
        var reduced = full.geometrySubset(replacements::get);
        reduced.indexEmptyBranches();
        return reduced;
    }

    /** Rank whole cubes across bones, including models with just one cube per bone. Never slice faces. */
    private static void reduceToBudget(GeoModel full, Int2ObjectOpenHashMap<List<BakedCube>> replacements,
                                       int quads, int percent) {
        int budget = Math.max(24, Math.ceilDiv(quads * percent, 100));
        if (quads <= budget) return;
        var bones = full.bakedBones();
        int count = 0;
        for (int i = 0; i < bones.size(); i++) count += replacements.getOrDefault(i, bones.get(i).cubes).size();
        // Sort packed scores instead of allocating a sortable object for every cube. Keep the same
        // priority order at every level so a stronger setting never brings back discarded detail.
        var ranks = new long[count];
        var costs = new int[count];
        int cursor = 0;
        for (int i = 0; i < bones.size(); i++) {
            var cubes = replacements.getOrDefault(i, bones.get(i).cubes);
            int anchor = cursor;
            float largest = 0;
            for (BakedCube cube : cubes) {
                float area = projectedArea(cube);
                if (area > largest) {
                    largest = area;
                    anchor = cursor;
                }
                ranks[cursor] = ((long) Float.floatToIntBits(area) << 32) | cursor;
                costs[cursor++] = cube.quads.size();
            }
            // Prefer the main shape of each moving part over similarly sized ornamentation.
            if (largest > 0) ranks[anchor] = ((long) Float.floatToIntBits(largest * 2) << 32) | anchor;
        }
        Arrays.sort(ranks);
        var keep = new BitSet(count);
        for (int i = count - 1; i >= 0 && budget > 0; i--) {
            int id = (int) ranks[i];
            keep.set(id);
            budget -= costs[id];
        }
        cursor = 0;
        for (int i = 0; i < bones.size(); i++) {
            var cubes = replacements.getOrDefault(i, bones.get(i).cubes);
            int end = cursor + cubes.size();
            if (keep.nextClearBit(cursor) < end) {
                var selected = new ArrayList<BakedCube>();
                for (int j = cursor; j < end; j++) if (keep.get(j)) selected.add(cubes.get(j - cursor));
                replacements.put(i, List.copyOf(selected));
            }
            cursor = end;
        }
    }

    private static float projectedArea(BakedCube cube) {
        float max = 0;
        for (var quad : cube.quads) {
            float[] v = quad.positions;
            float ax = v[3] - v[0], ay = v[4] - v[1], az = v[5] - v[2];
            float bx = v[9] - v[0], by = v[10] - v[1], bz = v[11] - v[2];
            float x = ay * bz - az * by, y = az * bx - ax * bz, z = ax * by - ay * bx;
            max = Math.max(max, x * x + y * y + z * z);
        }
        return max;
    }
}
