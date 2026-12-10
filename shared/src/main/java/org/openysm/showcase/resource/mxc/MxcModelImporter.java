package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawDataFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawSubEntity;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawTexture;
import org.openysm.showcase.util.DigestUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

/** Imports a complete MXC file as a normal local or server-installed model. */
public final class MxcModelImporter {
    public static final String IMPORT_REVISION = "OpenYSM Showcase MXC import 1";
    private static final int MAX_MANIFEST_BYTES = 4 << 20;
    private static final int MAX_DEFINITION_BYTES = 32 << 20;
    private static final int MAX_STRING_DATA_BYTES = 9 << 20;
    private static final int MAX_TARGETS = 65;

    private MxcModelImporter() {}

    public static RawYsmModel read(Path source) throws IOException {
        MxcContainer container = MxcContainer.open(source);
        var manifestChunk = container.manifest();
        if (manifestChunk.storedSize() > MAX_MANIFEST_BYTES) throw new IOException("MXC manifest exceeds its byte limit");
        MxcProto manifest = MxcProto.parse(container.read(manifestChunk));
        MxcProto info = manifest.requiredMessage(3);
        MxcProto properties = info.requiredMessage(2);
        if (!container.modelId().equals(properties.text(1, "", 194))) throw new IOException("MXC model ID does not match its manifest");

        var result = new RawYsmModel();
        result.formatVersion = 65535;
        result.properties.sha256 = DigestUtil.sha256Hex((IMPORT_REVISION + '\0' + container.identity()).getBytes(StandardCharsets.US_ASCII));
        result.properties.isFree = properties.flag(2, false);
        var media = new MxcMedia(container);
        var programs = new MxcPrograms();
        MxcPresentation.read(result, info, media, programs);
        var bodyReader = new MxcModelData(programs);
        var targetIds = new HashSet<String>();
        for (MxcProto target : manifest.messages(1, MAX_TARGETS)) {
            String id = requiredName(target, 1, "target");
            if (!targetIds.add(id)) throw new IOException("Duplicate MXC target ID");
            applyTarget(result, target, id, media, bodyReader);
        }
        if (result.mainEntity.mainModel == null) throw new IOException("MXC requires a player target");
        MxcProto common = manifest.message(2);
        if (common != null) readCommon(result, common, media, programs);
        container.verifyRemaining();
        return result;
    }

    private static void applyTarget(RawYsmModel result, MxcProto target, String id, MxcMedia media,
                                    MxcModelData bodyReader) throws IOException {
        int kind = target.integer(2, 0);
        boolean player = id.equals("player");
        if (player ? kind != 1 : kind != 3 && kind != 4) throw new IOException("Unsupported MXC render target kind");
        var body = bodyReader.decode(media.definition(target.integer(4, 0), MAX_DEFINITION_BYTES, "model"), player);
        Map<String, RawTexture> textures = new LinkedHashMap<>();
        for (MxcProto entry : target.messages(5, 32)) {
            String name = requiredName(entry, 1, "texture");
            put(textures, name, media.texture(name, entry.requiredMessage(2)), "texture name");
        }
        if (player) {
            if (textures.isEmpty()) throw new IOException("MXC player target has no texture");
            result.mainEntity.mainModel = body.main();
            result.mainEntity.armModel = body.arm();
            result.mainEntity.textures.putAll(textures);
            result.mainEntity.animationFiles.putAll(body.animations());
            result.mainEntity.animationControllerFiles.addAll(body.controllers());
            readPlayerSettings(result, target.message(6));
        } else if (!textures.isEmpty()) {
            var attachment = new RawSubEntity();
            attachment.matchIds = target.strings(3, 64).toArray(String[]::new);
            attachment.model = body.main();
            attachment.animationFiles.putAll(body.animations());
            attachment.animationControllerFiles.addAll(body.controllers());
            // Entity replacement uses the manifest's configured texture when present, then the first variant.
            RawTexture texture = textures.get(result.properties.defaultTexture);
            if (texture == null) texture = textures.values().iterator().next();
            attachment.textures.put(texture.name, texture);
            (kind == 3 ? result.projectiles : result.vehicles).add(attachment);
        }
    }

    private static void readPlayerSettings(RawYsmModel result, MxcProto settings) throws IOException {
        if (settings == null) return;
        var properties = result.properties;
        properties.heightScale = settings.number(1, properties.heightScale);
        properties.widthScale = settings.number(2, properties.widthScale);
        if (properties.heightScale < 0 || properties.heightScale > 32 || properties.widthScale < 0 || properties.widthScale > 32) {
            throw new IOException("Invalid MXC player scale");
        }
        properties.renderLayersFirst = settings.flag(3, false);
        properties.allCutout = settings.flag(4, false);
        properties.guiNoLighting = settings.flag(5, false);
        // Snapshot programs already carry explicit execution-unit boundaries.
        properties.mergeMultilineExpr = false;
    }

    private static void readCommon(RawYsmModel result, MxcProto common, MxcMedia media, MxcPrograms programs) throws IOException {
        int strings = common.integer(2, 0);
        if (strings != 0) {
            MxcProto data = MxcProto.parse(media.definition(strings, MAX_STRING_DATA_BYTES, "strings"));
            for (MxcProto function : data.messages(1, 128)) {
                String name = requiredName(function, 1, "function");
                byte[] code = programs.decode(function.requiredMessage(2)).getBytes(StandardCharsets.UTF_8);
                put(result.functionFiles, name, new RawDataFile(DigestUtil.sha256Hex(code), code), "function name");
            }
        }
        for (MxcProto sound : common.messages(1, 64)) {
            put(result.soundFiles, requiredName(sound, 1, "sound"), media.sound(sound), "sound name");
        }
    }

    static String requiredName(MxcProto message, int field, String type) throws IOException {
        String name = message.text(field, "", 256);
        if (name.isBlank() || name.chars().anyMatch(Character::isISOControl)) throw new IOException("Invalid MXC " + type + " name");
        return name;
    }

    static <V> void put(Map<String, V> values, String key, V value, String type) throws IOException {
        if (values.putIfAbsent(key, value) != null) throw new IOException("Duplicate MXC " + type);
    }
}
