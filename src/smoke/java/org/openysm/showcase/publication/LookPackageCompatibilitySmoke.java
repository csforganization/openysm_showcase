package org.openysm.showcase.publication;

import net.minecraft.resources.Identifier;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import org.openysm.showcase.client.gui.ModelMetadataPresenter;
import org.openysm.showcase.client.model.ModelAssemblyFactory;
import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.client.texture.OuterFileTexture;
import org.openysm.showcase.molang.runtime.ExpressionEvaluatorImpl;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMBinarySerializer;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.models.forms.AbstractConfig;
import org.openysm.showcase.resource.models.forms.RadioConfig;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Synthetic projection and observer assembly checks invoked by the package smoke. */
public final class LookPackageCompatibilitySmoke {
    private static final int LIMIT = 4 << 20;
    private static final String CUSTOM_SLOT = "author.动作";
    private static final String BUTTON_ID = "fixture";
    private static final String FORM_KEY = "properties.extra_animation_buttons.fixture.config_forms.0";
    private static final String FIRST_OPTION = "雾 🦊";
    private static final String SECOND_OPTION = "Brilliant";
    private static final String FIRST_SOURCE = "v.fixture_mode = 0;";
    private static final String SECOND_SOURCE = "v.fixture_mode = 1;";

    private LookPackageCompatibilitySmoke() {}

    public static void run(Path frame) throws Exception {
        var local = sample();
        var descriptor = LookPackage.pack(local, frame, LIMIT, LIMIT);
        check(LookPackage.validate(frame, descriptor.packedBytes(), descriptor.unpackedBytes()).equals(descriptor),
                "compatibility fixture validates at its exact package size");
        RawYsmModel decoded;
        try (var input = Files.newInputStream(frame)) {
            decoded = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
        }
        var geometry = decoded.mainEntity.mainModel;
        var texture = decoded.mainEntity.textures.get("skin");
        check(geometry.textureWidth == 4096 && geometry.textureHeight == 4096 && texture.width == 2 && texture.height == 2,
                "logical 4096 atlas and 2-pixel bitmap dimensions are independent");
        check(new ArrayList<>(decoded.mainEntity.animationFiles.keySet()).equals(List.of("main", CUSTOM_SLOT)),
                "ordinary and custom slot keys and order");
        check(new ArrayList<>(decoded.properties.extraAnimations.keySet()).equals(List.of("", " ", ".", "extra0")),
                "blank and dot display action keys retain their encounter order");
        var group = decoded.properties.extraAnimationButtons.getFirst();
        var radio = group.forms.getFirst();
        check(group.name.equals("Fixture options") && group.description.equals("Choose a mode\nExample")
                && radio.title.equals("Fixture settings") && radio.description.equals("Mode selection")
                && radio.defaultValue.equals("v.fixture_mode"), "authored form text and bound value");
        check(new ArrayList<>(radio.labels.keySet()).equals(List.of(FIRST_OPTION, SECOND_OPTION))
                && new ArrayList<>(radio.labels.values()).equals(List.of(FIRST_SOURCE, SECOND_SOURCE)),
                "authored radio labels and matching expression source order");
        check(new ArrayList<>(decoded.languageFiles.keySet()).equals(List.of("en_us", "zh_cn"))
                && decoded.languageFiles.get("en_us").hash.isEmpty() && decoded.metadata.links.isEmpty(),
                "translations are projected without source hashes or link metadata");
        // The observer assigns the authenticated package digest immediately before assembly.
        decoded.properties.sha256 = descriptor.sha256();
        checkObserver(decoded);
        checkPeerProfiles(frame);
        checkV17WireContract();
        checkLimits(local, frame);
        checkCachedAnimationsAndAttachments(frame);
    }

    private static void checkV17WireContract() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            check(LookProtocol.VERSION == 20 && LookProtocol.V19_VERSION == 19
                            && LookProtocol.V19ToServer.TYPE.id().toString().equals("openysm_showcase:appearance_v19_c2s")
                            && LookProtocol.V19ToClient.TYPE.id().toString().equals("openysm_showcase:appearance_v19_s2c"),
                    "preserve the intermediate release channels");
            LookProtocol.V19ToServer.CODEC.encode(buffer, new LookProtocol.V19ToServer(new LookProtocol.Hello(false, true)));
            check(ByteBufUtil.hexDump(buffer).equals("000001"), "v19 Hello golden bytes");
            buffer.clear();
            check(LookProtocol.V17_VERSION == 17
                            && LookProtocol.V17ToServer.TYPE.id().toString().equals("openysm_showcase:appearance_v17_c2s")
                            && LookProtocol.V17ToClient.TYPE.id().toString().equals("openysm_showcase:appearance_v17_s2c"),
                    "fixed v17 release channels");
            LookProtocol.V17ToServer.CODEC.encode(buffer, new LookProtocol.V17ToServer(new LookProtocol.Hello(false, true)));
            check(ByteBufUtil.hexDump(buffer).equals("000001"), "v17 Hello golden bytes");
            buffer.clear();
            UUID id = new UUID(1, 2);
            check(LookProtocol.BotTarget.TYPE.id().toString().equals("openysm_showcase:carpet_target_v1"),
                    "Carpet target notifications have an independent capability");
            for (var panel : LookProtocol.BotPanel.values()) {
                var target = new LookProtocol.BotTarget(id, 402, panel, panel != LookProtocol.BotPanel.REMOVE,
                        panel == LookProtocol.BotPanel.INVENTORY ? 12 : -1);
                LookProtocol.BotTarget.CODEC.encode(buffer, target);
                check(LookProtocol.BotTarget.CODEC.decode(buffer).equals(target) && !buffer.isReadable(),
                        "Carpet target round trip: " + panel);
                buffer.clear();
            }
            LookProtocol.V17ToServer.CODEC.encode(buffer, new LookProtocol.V17ToServer(
                    new LookProtocol.Pull(9, id, 300, 5, false)));
            check(ByteBufUtil.hexDump(buffer).equals("040900000000000000010000000000000002ac020500"),
                    "v17 Pull golden bytes");
            buffer.clear();
            LookProtocol.V17ToClient.CODEC.encode(buffer, new LookProtocol.V17ToClient(new LookProtocol.Gone(id, 9)));
            check(ByteBufUtil.hexDump(buffer).equals("020000000000000001000000000000000209"), "v17 Gone golden bytes");
            buffer.clear();
            LookProtocol.V17ToClient.CODEC.encode(buffer, new LookProtocol.V17ToClient(new LookProtocol.MaidGone(id, 9)));
            check(ByteBufUtil.hexDump(buffer).equals("0d0000000000000001000000000000000209"), "v17 MaidGone golden bytes");
            buffer.clear();
            var maid = new LookProtocol.MaidAppearance(id, 3, 9, "fixture", "skin", "ab".repeat(32), 128, 4096,
                    LookProtocol.Mode.PUBLIC, new LookProtocol.Playback("dance", 2, 5, true, Map.of()));
            var cleared = maid.withoutBody();
            LookProtocol.V17ToClient.CODEC.encode(buffer, new LookProtocol.V17ToClient(cleared));
            check(ByteBufUtil.hexDump(buffer).equals("0c00000000000000010000000000000002030902000000")
                            && LookProtocol.V17ToClient.CODEC.decode(buffer).message().equals(cleared) && !buffer.isReadable(),
                    "v17 empty editor receipt clears playback and body, not mode or revision");
            buffer.clear();
            // Generated with the official client 1.2.2 core, not the development encoder.
            buffer.writeBytes(java.util.HexFormat.of().parseHex(
                    "0000000000000000010000000000000002018080800404040210000764656661756c7404736b696e00010100"));
            var policy = new LookProtocol.Policy(id, new LookProtocol.Limits(true, 8 << 20, 4, 4, 2, 16),
                    "default", "skin", false, LookProtocol.Mode.LOCAL, true, LookProtocol.Mode.VANILLA);
            check(LookProtocol.V17ToClient.CODEC.decode(buffer).message().equals(policy) && !buffer.isReadable(),
                    "v17 explicit 8 MiB policy survives newer defaults");
        } finally { buffer.release(); }
    }

    private static void checkPeerProfiles(Path currentFrame) throws Exception {
        var current = sample();
        var currentDescriptor = LookPackage.pack(current, currentFrame, LIMIT, LIMIT);
        check(LookPackage.validate(currentFrame, currentDescriptor.packedBytes(), currentDescriptor.unpackedBytes(),
                        LookPackage.Profile.CURRENT).equals(currentDescriptor),
                "the current peer profile accepts the current LOOK body");
        check(LookPackage.validate(currentFrame, currentDescriptor.packedBytes(), currentDescriptor.unpackedBytes(),
                        LookPackage.Profile.V17).equals(currentDescriptor),
                "logical atlas units are not charged as physical pixels by v17");

        var range = new ConfigForm();
        range.type = "range";
        range.max = LookPackage.MAX_FORM_INPUT;
        current.properties.extraAnimationButtons.getFirst().forms.add(range);
        var withRange = LookPackage.pack(current, currentFrame, LIMIT);
        check(LookPackage.verifyBody(currentFrame, LIMIT, withRange.unpackedBytes()).readers().contains(LookPackage.Profile.V17)
                        && LookPackage.validate(currentFrame, LIMIT, withRange.unpackedBytes(), LookPackage.Profile.V17).equals(withRange),
                "shared form limits are independent of v17 coordinate limits");

        for (int side : new int[] {2048, 2049, 4096, 16384, 16385}) {
            for (boolean wide : new boolean[] {true, false}) {
                var model = baseModel();
                var skin = model.mainEntity.textures.get("skin");
                skin.width = wide ? side : 1;
                skin.height = wide ? 1 : side;
                skin.data = new byte[4 * side];
                var d = LookPackage.pack(model, currentFrame, LIMIT, LIMIT);
                var verified = LookPackage.verifyBody(currentFrame, d.packedBytes(), d.unpackedBytes());
                check(verified.descriptor().equals(d) && verified.readers().contains(LookPackage.Profile.V19)
                        && verified.readers().contains(LookPackage.Profile.V17) == (side <= 2048),
                        "single-pass classification respects both released bitmap limits");
                try {
                    LookPackage.validate(currentFrame, d.packedBytes(), d.unpackedBytes(), LookPackage.Profile.V17);
                    check(side <= 2048, "v17 accepted an oversized bitmap");
                } catch (LookPackage.Rejected failure) {
                    check(side > 2048 && failure.problem() == LookPackage.Problem.TEXTURE, "v17 bitmap boundary");
                }
            }
        }

        var previous = baseModel();
        previous.mainEntity.animationFiles.put("main", animation("walk", 1));
        var oldDescriptor = LookPackage.pack(previous, currentFrame, LIMIT, LIMIT, LookPackage.Profile.V17);
        check(LookPackage.validate(currentFrame, oldDescriptor.packedBytes(), oldDescriptor.unpackedBytes(),
                        LookPackage.Profile.V17).equals(oldDescriptor)
                        && LookPackage.validate(currentFrame, oldDescriptor.packedBytes(), oldDescriptor.unpackedBytes(),
                        LookPackage.Profile.CURRENT).equals(oldDescriptor),
                "a v17-compatible body remains readable by both profiles");

        var longClip = baseModel();
        longClip.mainEntity.animationFiles.put("main", animation("idle", 90_000));
        var longDescriptor = LookPackage.pack(longClip, currentFrame, LIMIT, LIMIT, LookPackage.Profile.CURRENT);
        boolean rejected = false;
        try {
            LookPackage.validate(currentFrame, longDescriptor.packedBytes(), longDescriptor.unpackedBytes(),
                    LookPackage.Profile.V17);
        } catch (IOException expected) { rejected = true; }
        check(rejected, "v17 rejects a current-only long idle clip");
        check(LookPackage.verifyBody(currentFrame, LIMIT, LIMIT).readers().equals(
                        java.util.Set.of(LookPackage.Profile.CURRENT, LookPackage.Profile.V19)),
                "v19 still sees long clips, unlike v17");
        for (var name : List.of("", " ", ".", "..")) {
            var model = baseModel();
            var bone = new RawBone();
            bone.name = name;
            model.mainEntity.mainModel.bones.add(bone);
            var body = LookPackage.pack(model, currentFrame, LIMIT, LIMIT);
            check(!LookPackage.verifyBody(currentFrame, LIMIT, LIMIT).readers().contains(LookPackage.Profile.V17),
                    "single-pass classifier withholds nonstandard bones from v17");
            try {
                LookPackage.validate(currentFrame, body.packedBytes(), body.unpackedBytes(), LookPackage.Profile.V17);
                throw new AssertionError("v17 must reject nonstandard bone keys");
            } catch (IOException expected) { check(expected.getMessage().contains("bone"), "rejected bone key"); }
        }
    }

    private static RawYsmModel sample() {
        var model = baseModel();
        model.mainEntity.mainModel.textureWidth = 4096;
        model.mainEntity.mainModel.textureHeight = 4096;
        model.mainEntity.animationFiles.put("main", animation("walk", 1));
        model.mainEntity.animationFiles.put(CUSTOM_SLOT, animation("gesture", 2));
        model.properties.extraAnimations.put("", "");
        model.properties.extraAnimations.put(" ", "");
        model.properties.extraAnimations.put(".", "");
        model.properties.extraAnimations.put("extra0", "gesture");
        model.metadata.links.put("fixture", "https://example.invalid/model");

        var group = new ExtraAnimationButton();
        group.id = BUTTON_ID;
        group.name = "Fixture options";
        group.description = "Choose a mode\nExample";
        var ignored = new ConfigForm();
        ignored.type = "unrecognized";
        group.forms.add(ignored);
        var radio = new ConfigForm();
        radio.type = "radio";
        radio.title = "Fixture settings";
        radio.description = "Mode selection";
        radio.defaultValue = "v.fixture_mode";
        radio.labels.put(FIRST_OPTION, FIRST_SOURCE);
        radio.labels.put(SECOND_OPTION, SECOND_SOURCE);
        group.forms.add(radio);
        model.properties.extraAnimationButtons.add(group);
        model.languageFiles.put("en_us", new RawLanguageFile("source only", Map.of(FORM_KEY + ".title", "Translated title")));
        model.languageFiles.put("zh_cn", new RawLanguageFile("source only", Map.of(FORM_KEY + ".labels.0", "翻译选项")));
        return model;
    }

    private static RawYsmModel baseModel() {
        var model = new RawYsmModel();
        model.properties.sha256 = "0".repeat(64);
        model.mainEntity.mainModel = new RawGeometry();
        model.mainEntity.mainModel.visibleBoundsOffset = new float[3];
        var texture = new RawTexture();
        texture.name = "skin";
        texture.width = texture.height = 2;
        texture.imageFormat = -1;
        texture.data = new byte[16];
        model.mainEntity.textures.put(texture.name, texture);
        return model;
    }

    private static RawAnimationFile animation(String name, float seconds) {
        var animation = new RawAnimation();
        animation.name = name;
        animation.loopMode = 1;
        animation.length = seconds;
        var file = new RawAnimationFile();
        file.animations.put(name, animation);
        return file;
    }

    private static void checkObserver(RawYsmModel decoded) throws Exception {
        ModelAssemblyFactory.buildAssembly(YSMClientMapper.buildParsedBundle(baseModel(), "fixture"), true);
        var assembly = ShowcaseModels.assemble(decoded);
        var animations = assembly.getAnimationBundle().getMainAnimations();
        check(animations.get("walk").animationLength == 20 && animations.get("walk").sourceKey.equals("main")
                && animations.get("gesture").animationLength == 40 && animations.get("gesture").sourceKey.equals(CUSTOM_SLOT),
                "observer resolves ordinary and custom-slot playback in the main animation table");
        var group = assembly.getModelData().getModelProperties().getExtraAnimationButtons().get(BUTTON_ID);
        var forms = group.getConfigForms();
        check(forms.length == 1 && forms[0] instanceof RadioConfig, "filtered form retains the authorized index");
        var radio = (RadioConfig) forms[0];
        var labels = radio.getLabels();
        check(ModelMetadataPresenter.getLocalizedModelStringForLocale(assembly, "fr_fr", FORM_KEY + ".title", radio.getTitle())
                .equals("Translated title"), "absent locale falls back to en_us");
        check(ModelMetadataPresenter.getLocalizedModelStringForLocale(assembly, "zh_cn", FORM_KEY + ".labels.0", labels.getKeyAt(0))
                .equals("翻译选项"), "current locale resolves the option's original ordinal");
        check(ModelMetadataPresenter.getLocalizedModelStringForLocale(assembly, "zh_cn", FORM_KEY + ".labels.1", labels.getKeyAt(1))
                .equals(SECOND_OPTION), "missing translation falls back to the authored label");
        var formSource = ShowcaseModels.class.getDeclaredMethod("formSource", AbstractConfig.class, float.class);
        formSource.setAccessible(true);
        check(FIRST_SOURCE.equals(formSource.invoke(null, radio, 0f)) && SECOND_SOURCE.equals(formSource.invoke(null, radio, 1f))
                && formSource.invoke(null, radio, 0.5f) == null && formSource.invoke(null, radio, 2f) == null,
                "observer still selects author-owned source by a bounded integral index");
    }

    private static void checkCachedAnimationsAndAttachments(Path frame) throws Exception {
        var model = baseModel();
        model.mainEntity.mainModel.modelType = 1;
        var locator = new RawBone();
        locator.name = "LeftHandLocator";
        locator.parentName = "RemovedRoot";
        model.mainEntity.mainModel.bones.add(locator);
        var first = animation("first.custom", 1);
        var second = animation("second.custom", 2);
        var duplicate = new RawAnimation();
        duplicate.name = "priority";
        duplicate.length = 3;
        first.animations.put("priority", duplicate);
        var main = animation("priority", 4);
        main.animType = 1;
        var last = new RawAnimation();
        last.name = "priority";
        last.length = 6;
        second.animations.put("priority", last);
        model.mainEntity.animationFiles.put("custom-first", first);
        model.mainEntity.animationFiles.put("main", main);
        model.mainEntity.animationFiles.put("custom-second", second);
        var armDotted = animation("fp.arm.left", 1);
        var armUnderscore = animation("fp.arm.right", 2);
        armDotted.animType = armUnderscore.animType = 11;
        model.mainEntity.animationFiles.put("fp.arm", armDotted);
        model.mainEntity.animationFiles.put("fp_arm", armUnderscore);
        var time = new RawTimelineEvent();
        time.timestamp = 0.25f;
        for (int item = 0; item < 1200; item++) time.events.add("0;");
        time.events.add("17;");
        first.animations.get("first.custom").timelineEvents.add(time);

        var arrow = new RawSubEntity();
        arrow.matchIds = new String[]{"minecraft:arrow"};
        arrow.model = model.mainEntity.mainModel;
        var texture = model.mainEntity.textures.get("skin");
        var normal = new RawTexture.SubTexture();
        normal.data = new byte[16];
        normal.width = normal.height = 2;
        normal.imageFormat = -1;
        normal.specularType = 1;
        texture.subTextures.add(normal);
        arrow.textures.put(texture.name, texture);
        arrow.animationFiles.put("early", animation("projectile.early", 1));
        arrow.animationFiles.put("late", animation("projectile.late", 2));
        model.projectiles.add(arrow);

        var source = ModelAssemblyFactory.buildAssembly(YSMClientMapper.buildParsedBundle(model, "format-test"), false);
        check(source.getAnimationBundle().getArmAnimations().containsKey("fp.arm.left"), "dotted first-person alias before caching");
        RawYsmModel cached;
        try (var cache = YSMBinarySerializer.serialize(model, 32, false);
             var reader = new YSMBinaryDeserializer(cache.toArray(), 32)) {
            cached = reader.deserializeKeepOpen();
        }
        check(new ArrayList<>(cached.mainEntity.animationFiles.keySet()).equals(List.of("unknown", "main", "unknown.3", "fp_arm")),
                "numeric cache slots retain all animation files in encounter order");
        var descriptor = LookPackage.pack(cached, frame, LIMIT, LIMIT);
        RawYsmModel received;
        try (var input = Files.newInputStream(frame)) {
            received = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
        }
        received.properties.sha256 = descriptor.sha256();
        var observer = ShowcaseModels.assemble(received);
        var body = observer.getAnimationBundle();
        var clips = body.getMainAnimations();
        var instructions = clips.get("first.custom").customInstructionKeyframes.getFirst().getEventData();
        check(clips.containsKey("second.custom") && clips.get("priority").animationLength == 120,
                "cache and publication retain distinct clips and last-definition precedence");
        check(body.getArmAnimations().keySet().containsAll(List.of("fp.arm.left", "fp.arm.right"))
                && !clips.containsKey("fp.arm.left"), "both first-person files reach the arm table");
        check(instructions.length == 1201 && instructions[1200].evalAsFloat(new ExpressionEvaluatorImpl<>(new Object())) == 17,
                "dense timeline preserves the last instruction and evaluates it");
        check(body.getMainModel().leftHandIds.size() == 1, "missing parent ends the locator chain at its available root");
        var projectile = observer.getProjectileModels().get(Identifier.parse("minecraft:arrow"));
        check(projectile.getAnimations().keySet().containsAll(List.of("projectile.early", "projectile.late")),
                "multiple attachment animation files reach playback");
        check(((OuterFileTexture) projectile.getTexture()).getSuffixTextures().size() == 1,
                "attachment texture retains its authored normal map");
    }

    private static void checkLimits(RawYsmModel model, Path frame) throws Exception {
        for (int i = 0; i < 13; i++) model.mainEntity.animationFiles.put("custom-" + i, new RawAnimationFile());
        var descriptor = LookPackage.pack(model, frame, LIMIT, LIMIT);
        try (var input = Files.newInputStream(frame)) {
            var copy = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
            check(new ArrayList<>(copy.mainEntity.animationFiles.keySet())
                    .equals(new ArrayList<>(model.mainEntity.animationFiles.keySet())), "15 animation slots retain order");
        }
        model.mainEntity.mainModel.textureWidth = 0;
        reject("geometry texture width", () -> LookPackage.pack(model, frame, LIMIT, LIMIT));
        model.mainEntity.mainModel.textureWidth = 4096;
        model.mainEntity.textures.get("skin").width = 0;
        reject("texture dimensions", () -> LookPackage.pack(model, frame, LIMIT, LIMIT));
        model.mainEntity.textures.get("skin").width = 2;
        model.properties.extraAnimationButtons.getFirst().name = "\uD800";
        reject("invalid UTF-8", () -> LookPackage.pack(model, frame, LIMIT, LIMIT));

        rejectBody("invalid UTF-8", out -> {
            out.writeByte(1);
            text(out, "en_us");
            out.writeByte(1);
            text(out, "title");
            out.writeByte(1);
            out.writeByte(0xc0);
        });
        var expanded = baseModel();
        String longValue = "x".repeat(8192);
        for (int locale = 0; locale < 65; locale++) {
            var language = new RawLanguageFile();
            if (locale < 4) {
                for (int i = 0; i < 4097; i++) {
                    language.data.put("key" + i, locale == 0 && i < 257 ? longValue : "");
                }
            }
            expanded.languageFiles.put("locale_" + locale, language);
        }
        var metadata = LookPackage.pack(expanded, frame, LIMIT, LIMIT);
        check(metadata.equals(LookPackage.validate(frame, LIMIT, LIMIT)), "large metadata streams at the same limits");
        try (var input = Files.newInputStream(frame)) {
            var copy = LookPackage.readExact(input, metadata.packedBytes(), metadata.unpackedBytes());
            check(copy.languageFiles.size() == 65 && copy.languageFiles.get("locale_0").data.size() == 4097
                    && copy.languageFiles.get("locale_0").data.get("key256").equals(longValue)
                    && copy.languageFiles.get("locale_3").data.containsKey("key4096"),
                    "locale count, per-locale translations, and metadata bytes and items exceed former caps");
        }
    }

    /** Replace the empty language section of a synthetic body and exercise both reader modes. */
    private static void rejectBody(String problem, BodyWriter writer) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        LookPackagePayload.write(out, () -> LIMIT - bytes.size(), baseModel());
        byte[] base = bytes.toByteArray();
        check(base[base.length - 1] == 0, "empty language section");
        bytes.reset();
        out.write(base, 0, base.length - 1);
        writer.write(out);
        byte[] body = bytes.toByteArray();
        for (boolean materialize : new boolean[]{false, true}) {
            var input = new ByteArrayInputStream(body);
            reject(problem, () -> LookPackagePayload.read(new DataInputStream(input), input::available, materialize));
        }
    }

    private static void text(DataOutputStream out, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        check(encoded.length <= 127, "short text fixture");
        out.writeByte(encoded.length);
        out.write(encoded);
    }

    private static void reject(String problem, IoAction action) throws IOException {
        try {
            action.run();
        } catch (IOException expected) {
            if (expected.getMessage().contains(problem)) return;
            throw new AssertionError("Expected " + problem, expected);
        }
        throw new AssertionError("Accepted an invalid package: " + problem);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface BodyWriter { void write(DataOutputStream out) throws IOException; }

    @FunctionalInterface
    private interface IoAction { void run() throws IOException; }
}
