package org.openysm.showcase.publication.client;

import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimationFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawGeometry;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawKeyframe;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Projects a private upload snapshot into LOOK v5 numeric ranges and RGBA pixels. */
final class ShowcaseLookProjection {
    private static final float LOOK_BOUNDS_LIMIT = 65_536f;
    private static final float LOOK_KEYFRAME_LIMIT = 1_000_000f;

    private ShowcaseLookProjection() {}

    /** Takes ownership of the freshly decoded upload snapshot, never a catalog model or file. */
    static LookPackage.Descriptor pack(RawYsmModel source, Path file, int packedLimit, int unpackedLimit) throws IOException {
        var meshNames = new HashSet<String>();
        projectGeometry(source.mainEntity.mainModel, meshNames);
        projectGeometry(source.mainEntity.armModel, meshNames);
        for (var sub : source.vehicles) projectGeometry(sub.model, meshNames);
        for (var sub : source.projectiles) projectGeometry(sub.model, meshNames);

        // Be conservative across animation slots and attachments: only a name absent from every
        // mesh is safe to project. Keep the track itself; an empty clip has different semantics.
        projectAnimations(source.mainEntity.animationFiles.values(), meshNames);
        for (var sub : source.vehicles) projectAnimations(sub.animationFiles.values(), meshNames);
        for (var sub : source.projectiles) projectAnimations(sub.animationFiles.values(), meshNames);
        ShowcaseGrayPng.project(source, unpackedLimit);
        return LookPackage.pack(source, file, packedLimit, unpackedLimit);
    }

    private static void projectGeometry(RawGeometry geometry, Set<String> meshNames) {
        if (geometry == null) return;
        for (var bone : geometry.bones) meshNames.add(bone.name);
        // The renderer does not consume the authored visible bounds. Keep in-range metadata and
        // only clamp finite overflow; actual geometry and non-finite input still reach the validator.
        geometry.visibleBoundsWidth = limitFinite(geometry.visibleBoundsWidth, LOOK_BOUNDS_LIMIT);
        geometry.visibleBoundsHeight = limitFinite(geometry.visibleBoundsHeight, LOOK_BOUNDS_LIMIT);
        if (geometry.visibleBoundsOffset == null) return;
        for (int i = 0; i < geometry.visibleBoundsOffset.length; i++) {
            geometry.visibleBoundsOffset[i] = limitFinite(geometry.visibleBoundsOffset[i], LOOK_BOUNDS_LIMIT);
        }
    }

    private static void projectAnimations(Iterable<RawAnimationFile> files, Set<String> meshNames) {
        for (var file : files) {
            for (var animation : file.animations.values()) {
                for (var track : animation.boneAnimations) {
                    if (meshNames.contains(track.boneName)) continue;
                    projectFrames(track.position);
                    projectFrames(track.rotation);
                    projectFrames(track.scale);
                }
            }
        }
    }

    private static void projectFrames(List<RawKeyframe> frames) {
        for (var frame : frames) {
            projectComponents(frame.postData);
            if (frame.hasPreData) projectComponents(frame.preData);
        }
    }

    private static void projectComponents(Object[] components) {
        if (components == null) return;
        for (int i = 0; i < components.length; i++) {
            if (components[i] instanceof Float value && Float.isFinite(value) && Math.abs(value) > LOOK_KEYFRAME_LIMIT) {
                components[i] = Math.copySign(LOOK_KEYFRAME_LIMIT, value);
            }
        }
    }

    private static float limitFinite(float number, float max) {
        return Float.isFinite(number) ? Math.clamp(number, -max, max) : number;
    }
}
