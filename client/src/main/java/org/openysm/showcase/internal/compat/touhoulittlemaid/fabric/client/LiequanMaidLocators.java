package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import com.mojang.blaze3d.vertex.PoseStack;
import org.openysm.showcase.geckolib3.core.processor.IBone;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.util.RenderUtils;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Submit Liequan's own layers at the animated anchors used by Showcase. */
record LiequanMaidLocators(AnimatedGeoModel model, PoseStack poses) implements BiFunction<String, Consumer<PoseStack>, Boolean> {
    @Override
    public Boolean apply(String name, Consumer<PoseStack> visitor) {
        return switch (name) {
            case "Head" -> visit(model.headBones(), visitor);
            case "BackpackLocator" -> visit(model.backpackBones(), visitor);
            // AnimatedGeoModel stores extra left hands in rightHandChain and vice versa.
            case "LeftHandLocator" -> hands(model.leftHandBones(), model.rightHandChain(), visitor);
            case "RightHandLocator" -> hands(model.rightHandBones(), model.leftHandChains(), visitor);
            default -> false;
        };
    }

    private boolean hands(List<IBone> primary, List<List<IBone>> extra, Consumer<PoseStack> visitor) {
        boolean found = visit(primary, visitor);
        for (var chain : extra) found |= visit(chain, visitor);
        return found;
    }

    private boolean visit(List<IBone> chain, Consumer<PoseStack> visitor) {
        if (chain.isEmpty()) return false;
        if (RenderUtils.isLocatorHidden(chain)) return true;
        poses.pushPose();
        try {
            if (!RenderUtils.prepMatrixForLocator(poses, chain) && poses.last().pose().isFinite()) visitor.accept(poses);
        } finally {
            poses.popPose();
        }
        return true;
    }
}
