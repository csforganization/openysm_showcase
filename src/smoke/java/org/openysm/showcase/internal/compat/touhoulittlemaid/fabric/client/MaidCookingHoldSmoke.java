package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.geckolib3.core.molang.MolangParser;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoBone;
import org.openysm.showcase.geckolib3.util.json.JsonAnimationUtils;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.models.GeometryDescription;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Exercise the bundled tool tracks and Liequan's locator contract without a game window. */
public final class MaidCookingHoldSmoke {
    public static void main(String[] args) throws Exception {
        var arm = builtin("animations/arm.animation.json");
        var parser = new MolangParser(Map.of());
        var draw = JsonAnimationUtils.deserializeJsonToAnimation(
                JsonAnimationUtils.getAnimation(arm, "hold_mainhand:shovel"), parser, true);
        var neutral = JsonAnimationUtils.deserializeJsonToAnimation(
                JsonAnimationUtils.getAnimation(arm, "hold_mainhand:empty"), parser, true);
        var swing = JsonAnimationUtils.deserializeJsonToAnimation(
                JsonAnimationUtils.getAnimation(builtin("animations/main.animation.json"), "swing_hand"), parser, true);

        var spatula = Identifier.parse("kaleidoscope_cookery:kitchen_shovel");
        check(!ShowcaseMaidAnimatable.usePlainSpatulaHold("default", spatula, draw), "authored shovel track");
        draw.isFromPrimaryAssembly = true;
        check(ShowcaseMaidAnimatable.usePlainSpatulaHold("default", spatula, draw), "bundled spatula");
        check(!ShowcaseMaidAnimatable.usePlainSpatulaHold("custom", spatula, draw), "inherited shovel track");
        check(!ShowcaseMaidAnimatable.usePlainSpatulaHold("default", Identifier.parse("minecraft:iron_shovel"), draw),
                "ordinary shovel");
        check(!ShowcaseMaidAnimatable.usePlainSpatulaHold("default", Identifier.parse("other:kitchen_shovel"), draw),
                "unrelated namespace");
        check(!ShowcaseMaidAnimatable.usePlainSpatulaHold("default", spatula, null), "missing track");

        var grip = draw.boneAnimations.stream().filter(track -> track.boneName.equals("RightHandLocator"))
                .findFirst().orElseThrow();
        var scale = grip.scaleKeyFrames.stream().filter(frame -> frame.startTick <= 0 && frame.endTick >= 15)
                .findFirst().orElseThrow();
        check(scale.zeroAxes() == 7, "the original draw hides the grip for 15 ticks");
        check(neutral.isEmpty(), "neutral hold must leave the grip and swing untouched");
        check(swing.animationLength > 0 && swing.animationLength < scale.endTick
                && swing.boneAnimations.stream().anyMatch(track -> track.boneName.equals("RightArm")
                        && !track.rotationKeyFrames.isEmpty()), "an entire short swing fits inside the hidden interval");
        var model = handModel();
        var locator = model.rightHandBones().getLast();
        var hidden = Objects.requireNonNull(scale.constantPoint());
        locator.setScaleX(hidden.x);
        locator.setScaleY(hidden.y);
        locator.setScaleZ(hidden.z);
        check(visits(model) == 0, "a hidden locator must not force a fallback draw");

        var visible = new AnimatedGeoModel(model.getGeoModel());
        check(visits(visible) == 1, "neutral hold must visit the real grip exactly once");
        visible.rightHandBones().getFirst().setHidden(false, true);
        check(visits(visible) == 0, "an authored parent hide must still win");
        System.out.println("Liequan cooking hold passed: default spatula, authored and inherited clips, locator visibility.");
    }

    private static JsonObject builtin(String file) throws IOException {
        String path = "/assets/openysm_showcase/builtin/default/" + file;
        try (var stream = Objects.requireNonNull(MaidCookingHoldSmoke.class.getResourceAsStream(path), path)) {
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static AnimatedGeoModel handModel() throws IOException {
        // Keep the real parent chain. Geometry and pivots are irrelevant to the visibility predicate.
        var geometry = builtin("models/main.json").getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        var parents = new LinkedHashMap<String, String>();
        for (var entry : geometry.getAsJsonArray("bones")) {
            var bone = entry.getAsJsonObject();
            parents.put(bone.get("name").getAsString(), bone.has("parent") ? bone.get("parent").getAsString() : "");
        }
        GeoBone[] bones = parents.keySet().stream()
                .map(name -> new GeoBone(name, false, false, false, 0, 0, 0, 0, 0, 0)).toArray(GeoBone[]::new);
        return new AnimatedGeoModel(YSMClientMapper.buildMesh(bones, parents,
                new GeometryDescription("geometry.grip", 16, 16, 1, 1, new double[3]), new boolean[1]));
    }

    private static int visits(AnimatedGeoModel model) {
        var locators = new LiequanMaidLocators(model, new PoseStack());
        int[] count = {0};
        check(locators.apply("RightHandLocator", pose -> count[0]++), "right hand chain must be present");
        return count[0];
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
