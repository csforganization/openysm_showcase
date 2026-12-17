package org.openysm.showcase.publication.client;

import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class ShowcaseLookProjectionSmoke {
    private static final int LIMIT = 1 << 20;
    private static final String UNBOUND = "missing_effect";

    public static void main(String[] args) throws Exception {
        Path frame = Files.createTempFile("showcase-look-projection-", ".pack");
        try {
            var oversized = sample(-100_000_000f);
            oversized.mainEntity.mainModel.textureWidth = 131_072f;
            oversized.mainEntity.mainModel.visibleBoundsHeight = 6_250_003f;
            oversized.mainEntity.armModel.visibleBoundsOffset = new float[]{0f, -3_124_995.5f, 0f};
            oversized.vehicles.getFirst().model.visibleBoundsWidth = 80_000f;
            oversized.projectiles.getFirst().model.visibleBoundsHeight = -80_000f;
            var descriptor = LookPackage.pack(oversized, frame, LIMIT, LIMIT);
            check(descriptor.equals(LookPackage.validate(frame, LIMIT, LIMIT)), "authored bounds validate");
            try (var input = Files.newInputStream(frame)) {
                var copy = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
                check(copy.mainEntity.mainModel.visibleBoundsHeight == 6_250_003f
                                && copy.mainEntity.mainModel.textureWidth == 131_072f
                                && copy.mainEntity.armModel.visibleBoundsOffset[1] == -3_124_995.5f
                                && copy.vehicles.getFirst().model.visibleBoundsWidth == 80_000f
                                && copy.projectiles.getFirst().model.visibleBoundsHeight == -80_000f
                                && copy.mainEntity.mainModel.visibleBoundsWidth == 7f,
                        "authored dimensions and finite bounds survive on all mesh types");
                var clip = clip(copy);
                check(clip.length == 4f && clip.timelineEvents.getFirst().events.equals(List.of("v.test = 1;"))
                                && clip.boneAnimations.size() == 2,
                        "clip length, timeline, and track presence are preserved");
                check(clip.soundEffects.getFirst().timestamp == 0f
                                && clip.soundEffects.getFirst().effectName.equals("test_sound"),
                        "sound cues are independent of the projected pose tracks");
                var dormant = clip.boneAnimations.getFirst().position.getFirst();
                check(dormant.postData[1].equals(-100_000_000f) && dormant.preData[1].equals(100_000_000f)
                                && dormant.postData[0].equals("v.offset") && dormant.postData[2].equals(4f)
                                && dormant.timestamp == 0.5f && dormant.interpolationMode == 1,
                        "finite pre and post values are never rewritten");
                check(clip.boneAnimations.getLast().position.getFirst().postData[1].equals(21f), "live transforms are unchanged");
                for (var sub : List.of(copy.vehicles.getFirst(), copy.projectiles.getFirst())) {
                    var attachmentClip = sub.animationFiles.get("main").animations.get("clip");
                    var track = attachmentClip.boneAnimations.getFirst();
                    check(attachmentClip.boneAnimations.size() == 1 && track.boneName.equals(UNBOUND),
                            "an absent target does not erase an otherwise dormant clip");
                    for (var channel : List.of(track.position, track.rotation, track.scale)) {
                        check(channel.getFirst().postData[1].equals(-100_000_000f),
                                "all attachment channels keep their values");
                    }
                }
            }

            for (int mesh = 0; mesh < 4; mesh++) {
                var live = sample(-100_000_000f);
                var geometry = switch (mesh) {
                    case 0 -> live.mainEntity.mainModel;
                    case 1 -> live.mainEntity.armModel;
                    case 2 -> live.vehicles.getFirst().model;
                    default -> live.projectiles.getFirst().model;
                };
                geometry.bones.add(bone(UNBOUND)); // Even a locator without cubes can drive behavior.
                var d = LookPackage.pack(live, frame, LIMIT, LIMIT);
                try (var input = Files.newInputStream(frame)) {
                    var received = LookPackage.readExact(input, d.packedBytes(), d.unpackedBytes());
                    check(clip(received).boneAnimations.getFirst().position.getFirst().postData[1].equals(-100_000_000f),
                            "bound and unbound tracks use identical numeric semantics");
                }
            }
            var badBounds = sample(0f);
            badBounds.mainEntity.mainModel.visibleBoundsHeight = Float.NaN;
            rejects("visible bounds height", () -> LookPackage.pack(badBounds, frame, LIMIT, LIMIT));
            var badFrame = sample(0f);
            clip(badFrame).boneAnimations.getFirst().position.getFirst().preData[1] = Float.POSITIVE_INFINITY;
            rejects("animation value", () -> LookPackage.pack(badFrame, frame, LIMIT, LIMIT));
            var badPivot = sample(0f);
            badPivot.mainEntity.mainModel.bones.getFirst().pivot[1] = 65_537f;
            rejects("numeric value", () -> LookPackage.pack(badPivot, frame, LIMIT, LIMIT));
            verifyPng(frame);
            verifyFullResolution(frame);
            System.out.println("SHOWCASE LOOK PROJECTION PASS");
        } finally {
            Files.deleteIfExists(frame);
        }
    }

    private static void verifyFullResolution(Path frame) throws Exception {
        var model = sample(0f);
        var bones = model.mainEntity.mainModel.bones;
        bones.add(bone(""));
        clip(model).boneAnimations.getFirst().boneName = "";
        var skin = model.mainEntity.textures.get("skin");
        skin.width = skin.height = 4096;
        skin.data = new byte[4 * skin.width * skin.height];
        skin.data[0] = 51; // Keep color even under zero alpha.
        skin.data[skin.data.length - 1] = (byte) 255;
        var layer = new RawTexture.SubTexture();
        layer.specularType = 1;
        layer.width = 8192;
        layer.height = 2048;
        layer.imageFormat = -1;
        layer.data = skin.data;
        model.projectiles.getFirst().textures.get("skin").subTextures.add(layer);
        var wide = model.vehicles.getFirst().textures.get("skin");
        wide.width = 16_385;
        wide.data = new byte[wide.width * wide.height * 4];
        int max = LookProtocol.MAX_UNPACKED;
        int packed = LookProtocol.DEFAULT_LIMITS.packedLimit();
        check(packed == LookProtocol.MAX_PACKED && new LookProtocol.Limits(true, 12345, 4, 4, 2, 16).packedLimit() == 12345,
                "fresh server has no extra cap; explicit server policy still applies");
        var d = LookPackage.pack(model, frame, packed, max);
        check(d.unpackedBytes() > (128 << 20) && LookPackage.verifyBody(frame, packed, max).descriptor().equals(d),
                "large mixed texture set validates without a second source or pixel cap");
        try (var input = Files.newInputStream(frame)) {
            var copy = LookPackage.readExact(input, d.packedBytes(), d.unpackedBytes());
            var base = copy.mainEntity.textures.get("skin");
            var material = copy.projectiles.getFirst().textures.get("skin").subTextures.getFirst();
            check(copy.vehicles.getFirst().textures.get("skin").width == wide.width, "raw RGBA does not inherit encoded image limits");
            check(base.width == 4096 && base.height == 4096 && java.util.Arrays.equals(base.data, skin.data)
                    && material.width == 8192 && material.height == 2048 && java.util.Arrays.equals(material.data, layer.data),
                    "main and attachment material pixels are exact");
            check(copy.mainEntity.mainModel.bones.getLast().name.isEmpty()
                    && clip(copy).boneAnimations.getFirst().boneName.isEmpty(), "unnamed bone and track preserved");
        }
        bones.add(bone(""));
        try {
            LookPackage.pack(model, frame, LIMIT, max);
            throw new AssertionError("accepted duplicate empty bone names");
        } catch (IOException expected) {
            check(expected.getMessage().contains("duplicate bone name"), "duplicate detection still applies");
        }
    }

    private static void verifyPng(Path frame) throws Exception {
        // Same 2x2 intensities (32,64,128,192), as RGB, gray, and gray with alpha (0,32,128,255).
        var fixtures = List.of(
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAFklEQVR4nGNQUFBwcHBgaGhoOHDgAAAXTgThIwVjbAAAAABJRU5ErkJggg==",
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAAAAABX3VL4AAAADklEQVR4nGNQcGBoOAAAA2YBoSs2GRwAAAAASUVORK5CYII=",
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAQAAADYv8WvAAAAEklEQVR4nGNQYHBQYGhoOPAfAAmpA0D8zqQyAAAAAElFTkSuQmCC",
                // 16-bit gray and gray-alpha with nonzero low bytes, then 8-bit gray with tRNS.
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACEAAAAAAHTY67AAAAEklEQVR4nGNQ+O/wj6GB4cB/ABVVBJ1vuFPSAAAAAElFTkSuQmCC",
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACEAQAAACILxnsAAAAG0lEQVR4nGNQ+M/w36FB4T9DA0PD/wP///8HAEmfCboJc8DyAAAAAElFTkSuQmCC",
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAAAAABX3VL4AAAAAnRSTlMAQABPjKgAAAAOSURBVHicY1BwYGg4AAADZgGhKzYZHAAAAABJRU5ErkJggg==");
        int errors = 0;
        for (var fixture : fixtures) {
            var model = sample(0);
            var skin = model.mainEntity.textures.get("skin");
            byte[] png = java.util.Base64.getDecoder().decode(fixture);
            skin.imageFormat = 2;
            skin.data = png;
            for (var part : List.of(model.vehicles.getFirst(), model.projectiles.getFirst())) {
                var attachment = part.textures.get("skin");
                attachment.imageFormat = 0;
                attachment.data = png;
                var layer = new RawTexture.SubTexture();
                layer.specularType = 2;
                layer.width = layer.height = 2;
                layer.imageFormat = 2;
                layer.data = png;
                attachment.subTextures.add(layer);
            }
            var descriptor = LookPackage.pack(model, frame, LIMIT, LIMIT);
            check(descriptor.equals(LookPackage.validate(frame, LIMIT, LIMIT)), "PNG projection validates");
            try (var input = Files.newInputStream(frame);
                 var local = org.openysm.showcase.resource.YSMClientMapper.toTexture(png, 2, 2, 2).decode()) {
                var copy = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
                byte[] rgba = copy.mainEntity.textures.get("skin").data;
                check(skin.data == png && skin.imageFormat == 2, "shared writer must preserve the original PNG");
                for (var part : List.of(copy.vehicles.getFirst(), copy.projectiles.getFirst())) {
                    var attachment = part.textures.get("skin");
                    check(java.util.Arrays.equals(attachment.data, rgba)
                            && java.util.Arrays.equals(attachment.subTextures.getFirst().data, rgba), "attachment or layer changed");
                }
                try (var remote = org.openysm.showcase.resource.YSMClientMapper.toTexture(rgba, -1, 2, 2).decode()) {
                    for (int i = 0; i < 4; i++) {
                        int pixel = local.getPixel(i % 2, i / 2);
                        int received = remote.getPixel(i % 2, i / 2);
                        System.out.printf("PNG type=%d local=%08x LOOK red=%d remote=%08x%n", png[25], pixel, rgba[i * 4] & 255, received);
                        if (pixel != received) errors++;
                    }
                }
            }
        }
        check(errors == 0, "local vs public PNG mismatches: " + errors);

        var authored = sample(0);
        var image = new java.awt.image.BufferedImage(4096, 3, java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        image.getRaster().setSample(4095, 2, 0, 128);
        var encoded = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", encoded);
        var strip = authored.mainEntity.textures.get("skin");
        strip.width = image.getWidth();
        strip.height = image.getHeight();
        strip.imageFormat = 2;
        strip.data = encoded.toByteArray();
        var d = LookPackage.pack(authored, frame, LIMIT, LIMIT);
        try (var input = Files.newInputStream(frame)) {
            var decoded = LookPackage.readExact(input, d.packedBytes(), d.unpackedBytes()).mainEntity.textures.get("skin");
            check(decoded.width == 4096 && decoded.height == 3 && decoded.data[decoded.data.length - 4] == (byte) 128,
                    "large encoded grayscale preserves dimensions and last sample");
        }

        var invalid = sample(0);
        var gray = invalid.mainEntity.textures.get("skin");
        gray.imageFormat = 2;
        gray.data = java.util.Base64.getDecoder().decode(fixtures.get(1));
        try {
            LookPackage.pack(invalid, frame, LIMIT, 47);
            throw new AssertionError("unpacked limit ignored");
        } catch (LookPackage.Rejected failure) {
            check(failure.problem() == LookPackage.Problem.SIZE && gray.imageFormat == 2, "over-budget PNG mutated");
        }
        gray.width = 3;
        try {
            LookPackage.pack(invalid, frame, LIMIT, LIMIT);
            throw new AssertionError("accepted mismatched gray PNG dimensions");
        } catch (LookPackage.Rejected failure) {
            check(failure.problem() == LookPackage.Problem.TEXTURE, "expected a texture rejection");
        }
    }

    private static RawYsmModel sample(float dormantValue) {
        var model = new RawYsmModel();
        model.mainEntity.mainModel = geometry("body");
        model.mainEntity.armModel = geometry("arm");
        model.mainEntity.textures.put("skin", texture());
        model.mainEntity.animationFiles.put("extra", animationFile(dormantValue));
        model.vehicles.add(attachment("seat", "minecraft:boat", dormantValue));
        model.projectiles.add(attachment("shot", "minecraft:arrow", dormantValue));
        return model;
    }

    private static RawAnimationFile animationFile(float dormantValue) {
        var file = new RawAnimationFile();
        var animation = new RawAnimation();
        animation.name = "clip";
        animation.length = 4f;
        animation.boneAnimations.add(track(UNBOUND, dormantValue));
        animation.boneAnimations.add(track("body", 21f));
        var timeline = new RawTimelineEvent();
        timeline.timestamp = 1f;
        timeline.events.add("v.test = 1;");
        animation.timelineEvents.add(timeline);
        var sound = new RawSoundEffect();
        sound.effectName = "test_sound";
        animation.soundEffects.add(sound);
        file.animations.put(animation.name, animation);
        return file;
    }

    private static RawAnimation clip(RawYsmModel model) {
        return model.mainEntity.animationFiles.get("extra").animations.get("clip");
    }

    private static RawSubEntity attachment(String name, String match, float dormantValue) {
        var sub = new RawSubEntity();
        sub.matchIds = new String[]{match};
        sub.model = geometry(name);
        var file = animationFile(dormantValue);
        var clip = file.animations.get("clip");
        clip.timelineEvents.clear();
        clip.soundEffects.clear();
        clip.boneAnimations.removeLast();
        var track = clip.boneAnimations.getFirst();
        track.rotation = track(UNBOUND, dormantValue).position;
        track.scale = track(UNBOUND, dormantValue).position;
        sub.animationFiles.put("main", file);
        sub.textures.put("skin", texture());
        return sub;
    }

    private static RawGeometry geometry(String name) {
        var geometry = new RawGeometry();
        geometry.visibleBoundsWidth = 7f;
        geometry.visibleBoundsHeight = 9f;
        geometry.visibleBoundsOffset = new float[]{0f, 1.5f, 0f};
        geometry.bones.add(bone(name));
        return geometry;
    }

    private static RawBone bone(String name) {
        var bone = new RawBone();
        bone.name = name;
        return bone;
    }

    private static RawTexture texture() {
        var texture = new RawTexture();
        texture.name = "skin";
        texture.width = texture.height = 2;
        texture.imageFormat = -1;
        texture.data = new byte[16];
        return texture;
    }

    private static RawBoneAnimation track(String name, float value) {
        var track = new RawBoneAnimation();
        track.boneName = name;
        var frame = new RawKeyframe();
        frame.timestamp = 0.5f;
        frame.interpolationMode = 1;
        frame.hasPreData = true;
        frame.postData = new Object[]{"v.offset", value, 4f};
        frame.preData = new Object[]{0f, -value, 0f};
        track.position.add(frame);
        return track;
    }

    private static void rejects(String field, IoAction action) throws IOException {
        try {
            action.run();
        } catch (LookPackage.Rejected failure) {
            check(failure.problem() == LookPackage.Problem.NUMERIC && field.equals(failure.field()),
                    "expected numeric rejection for " + field + ", got " + failure.getMessage());
            return;
        }
        throw new AssertionError("expected numeric rejection for " + field);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface IoAction { void run() throws IOException; }
}
