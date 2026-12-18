package org.openysm.showcase.publication;

import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;
import org.openysm.showcase.audio.ModelOggTrack;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.publication.LookPackage.Problem;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;

import static org.openysm.showcase.publication.LookPackage.invalid;
import static org.openysm.showcase.publication.LookPackage.rejected;

/** The current body. Keep the reader and writer on the same field walk. */
final class LookPackagePayload {
    private static final int MAX_NAME_BYTES = 256;
    private static final int MAX_BONE_DEPTH = 64;
    private static final int MAX_FACES_PER_CUBE = 6;
    private static final int FACE_BYTES = (3 + 4 * 3 + 2 * 4) * Float.BYTES;
    private static final int MAX_BONE_NAME_REFS = 1024;
    private static final int MAX_SOUND_BYTES = 4 * 1024 * 1024;
    private static final int MAX_LOCALE_BYTES = 128;
    private static final int MAX_METADATA_KEY_BYTES = 1024;
    private static final int MAX_METADATA_TEXT_BYTES = 8192;

    // Estimates cover the decoded objects and their runtime copies, including collection storage.
    // Charge them on all three paths, even when streaming validation discards the corresponding data.
    private static final long RESOURCE_BYTES = 192L * 1024 * 1024;
    private static final int MAP_ENTRY_BYTES = 128;
    private static final int BONE_BYTES = 384;
    private static final int CUBE_BYTES = 128;
    // RawFace owns seven float arrays and a vertex array; baking adds quads and native vertex data.
    private static final int FACE_RESOURCE_BYTES = 576;
    // A continuous key owns one vector; retain the conservative charge for assembly overhead.
    // Playback adds a builder, a keyframe,
    // a vector and its possible constant-pool entry, plus references in three collections.
    private static final int KEYFRAME_BYTES = 384;
    private static final int PRE_VECTOR_BYTES = 128;
    // Only animation samples may use the extension. Tie it to actual transfer bytes so
    // tiny, highly compressible inputs cannot claim the full allowance. No wire change.
    private static final long MAX_KEY_EXTENSION = 768L << 20;
    private static final Float ZERO = 0f, ONE = 1f;
    private static final int INITIAL_LIST_CAPACITY = 256;

    private static final float MAX_COORDINATE = 65536f;
    private static final float MAX_TIME = 86400f;

    private final DataInputStream in;
    private final DataOutputStream out;
    private final IntSupplier remaining;
    private final boolean materialize;
    private final boolean validating;
    private final LookPackage.Profile profile;
    private final byte[] transferBuffer;
    private final TextReader textReader;
    private final TextWriter textWriter;
    private final ByteBuffer faceScratch;
    private final Set<String> structuralNames = new HashSet<>();
    private int structuralNameChars;
    private final Map<String, Integer> writtenBoneNames;
    private final List<String> readBoneNames;
    private long pixels, localTextureBytes, scanFaces;
    private long resourceBytes = RESOURCE_BYTES;
    private long keyAllowance;
    private int soundBytes;
    private final LookPackageExpression sources = new LookPackageExpression();

    private LookPackagePayload(DataInputStream in, DataOutputStream out, IntSupplier remaining, boolean materialize,
                               LookPackage.Profile profile) {
        this.in = in;
        this.out = out;
        this.remaining = remaining;
        this.materialize = materialize;
        this.profile = profile;
        this.validating = in != null && !materialize;
        transferBuffer = validating ? new byte[8192] : null;
        textReader = in == null ? null : new TextReader();
        textWriter = out == null ? null : new TextWriter();
        faceScratch = validating ? ByteBuffer.allocate(FACE_BYTES) : null;
        writtenBoneNames = out == null ? null : new HashMap<>();
        readBoneNames = in == null ? null : new ArrayList<>();
    }

    private static long keyExtension(LookPackage.Profile profile, int packedBytes) {
        if (profile != LookPackage.Profile.CURRENT) return 0;
        return Math.min(MAX_KEY_EXTENSION, 24L * Math.max(0, packedBytes - (1 << 20)));
    }

    // The final compressed length is only known after the frame is closed. Return the
    // minimum extension actually needed, not the total amount of keyframe data.
    static long write(DataOutputStream out, IntSupplier remaining, RawYsmModel model,
                      LookPackage.Profile profile) throws IOException {
        try {
            var writer = new LookPackagePayload(null, out, remaining, false, profile);
            long maximum = keyExtension(profile, Integer.MAX_VALUE);
            writer.keyAllowance = maximum;
            writer.model(model);
            return Math.max(0, maximum - writer.keyAllowance - writer.resourceBytes);
        } catch (NullPointerException | IllegalArgumentException e) {
            throw new IOException("Look package: invalid local model", e);
        }
    }

    static void write(DataOutputStream out, IntSupplier remaining, RawYsmModel model) throws IOException {
        checkExtension(write(out, remaining, model, LookPackage.Profile.CURRENT), 0);
    }

    static void checkExtension(long required, int packedBytes) throws IOException {
        if (required > keyExtension(LookPackage.Profile.CURRENT, packedBytes)) {
            throw rejected(Problem.RESOURCE, "decoded resource budget exceeded at keyframes");
        }
    }

    static RawYsmModel read(DataInputStream in, IntSupplier remaining, boolean materialize,
                            LookPackage.Profile profile, int packedBytes) throws IOException {
        var reader = new LookPackagePayload(in, null, remaining, materialize, profile);
        reader.keyAllowance = keyExtension(profile, packedBytes);
        return reader.model(new RawYsmModel());
    }

    static RawYsmModel read(DataInputStream in, IntSupplier remaining, boolean materialize) throws IOException {
        return read(in, remaining, materialize, LookPackage.Profile.CURRENT, 0);
    }

    private RawYsmModel model(RawYsmModel model) throws IOException {
        properties(model.properties);
        RawMainEntity entity = model.mainEntity;
        RawGeometry main = geometry(entity.mainModel, 1);
        RawGeometry arm = flag(entity.armModel != null) ? geometry(entity.armModel, 2) : null;
        Map<String, RawTexture> textures = textures(entity.textures, true, scanFaces);
        Map<String, RawAnimationFile> files = animationFiles(entity.animationFiles);
        List<RawAnimationControllerFile> controllerFiles = controllers(entity.animationControllerFiles);
        List<RawSubEntity> vehicles = list(model.vehicles, 5, 512, "vehicles", this::subEntity);
        List<RawSubEntity> projectiles = list(model.projectiles, 5, 512, "projectiles", this::subEntity);
        dataFiles(model.functionFiles, true);
        dataFiles(model.soundFiles, false);
        languageFiles(model.languageFiles);
        if (in != null) {
            entity.mainModel = main;
            entity.armModel = arm;
            entity.textures = textures;
            entity.animationFiles = files;
            entity.animationControllerFiles = controllerFiles;
            model.vehicles = vehicles;
            model.projectiles = projectiles;
        }
        return model;
    }

    private void properties(RawProperties properties) throws IOException {
        float widthScale = number(properties.widthScale, 0f, 32f, "width scale");
        float heightScale = number(properties.heightScale, 0f, 32f, "height scale");
        String defaultTexture = name(orEmpty(properties.defaultTexture), true, "default texture");
        int displayFlags = choice(bit(properties.renderLayersFirst, 1) | bit(properties.allCutout, 2)
                | bit(properties.mergeMultilineExpr, 4), 0, 7, "display flags");
        actionMappings(properties.extraAnimations);
        List<ExtraAnimationClassify> classes = list(properties.extraAnimationClassifies, 3, 160,
                "action classifications", this::actionClass);
        Set<String> ids = new HashSet<>();
        for (ExtraAnimationClassify actionClass : classes) {
            if (!ids.add(actionClass.id)) throw invalid("duplicate action classification id");
        }
        // Match the installed model's last definition for a repeated button ID.
        List<ExtraAnimationButton> definitions = null;
        if (out != null) {
            Map<String, ExtraAnimationButton> byId = new LinkedHashMap<>();
            for (ExtraAnimationButton button : properties.extraAnimationButtons) {
                String id = orEmpty(button.id);
                if (!byId.containsKey(id)) requireResources(256L * (byId.size() + 1), "form buttons");
                byId.put(id, button);
            }
            definitions = new ArrayList<>(byId.values());
        }
        List<ExtraAnimationButton> buttons = list(definitions, 4, 256, "form buttons", this::formButton);
        ids.clear();
        for (ExtraAnimationButton button : buttons) {
            if (!ids.add(orEmpty(button.id))) throw invalid("duplicate form button id");
        }
        if (in != null) {
            properties.extraAnimationButtons = buttons;
            properties.widthScale = widthScale;
            properties.heightScale = heightScale;
            properties.defaultTexture = defaultTexture;
            properties.renderLayersFirst = (displayFlags & 1) != 0;
            properties.allCutout = (displayFlags & 2) != 0;
            properties.mergeMultilineExpr = (displayFlags & 4) != 0;
            properties.extraAnimationClassifies = classes;
        }
    }

    private ExtraAnimationButton formButton(ExtraAnimationButton raw) throws IOException {
        if (in != null) raw = new ExtraAnimationButton();
        String id = metadataText(orEmpty(raw.id), LookPackage.MAX_FORM_ID_BYTES, true);
        if (!LookPackage.validFormId(id)) throw invalid("invalid form button id");
        String title = metadataText(orEmpty(raw.name), MAX_METADATA_TEXT_BYTES, false);
        String description = metadataText(orEmpty(raw.description), MAX_METADATA_TEXT_BYTES, false);
        List<ConfigForm> recognized = out == null ? List.of() : raw.forms.stream()
                .filter(form -> formType(form.type) != 0).limit(LookPackage.MAX_FORMS_PER_BUTTON + 1L).toList();
        List<ConfigForm> definitions = list(recognized, LookPackage.MAX_FORMS_PER_BUTTON, 4, 256,
                "button forms", true, this::form);
        if (in != null) {
            raw.id = id;
            raw.name = title;
            raw.description = description;
            raw.forms = definitions;
        }
        return raw;
    }

    private ConfigForm form(ConfigForm raw) throws IOException {
        if (in != null) raw = new ConfigForm();
        int type = choice(formType(raw.type), 1, 3, "form type");
        String title = metadataText(orEmpty(raw.title), MAX_METADATA_TEXT_BYTES, false);
        String description = metadataText(orEmpty(raw.description), MAX_METADATA_TEXT_BYTES, false);
        String bound = expression(orEmpty(raw.defaultValue));
        if (in != null) {
            raw.type = switch (type) { case 1 -> "checkbox"; case 2 -> "radio"; default -> "range"; };
            raw.defaultValue = bound;
            raw.title = title;
            raw.description = description;
        }
        if (type == 2) {
            int size = items(raw.labels.size(), LookPackage.MAX_FORM_OPTIONS, 2, MAP_ENTRY_BYTES, "radio options");
            if (out != null) {
                for (var option : raw.labels.entrySet()) {
                    metadataText(option.getKey(), MAX_METADATA_KEY_BYTES, true);
                    expression(orEmpty(option.getValue()));
                }
            } else {
                for (int i = 0; i < size; i++) {
                    String label = metadataText(null, MAX_METADATA_KEY_BYTES, true);
                    add(raw.labels, label, expression(null), "radio label");
                }
            }
        } else if (type == 3) {
            float limit = LookPackage.MAX_FORM_INPUT;
            float step = number(raw.step, -limit, limit, "form step");
            float min = number(raw.min, -limit, limit, "form minimum");
            float max = number(raw.max, -limit, limit, "form maximum");
            if (in != null) {
                raw.step = step;
                raw.min = min;
                raw.max = max;
            }
        }
        return raw;
    }

    private static int formType(String type) {
        return switch (orEmpty(type)) {
            case "checkbox" -> 1;
            case "radio" -> 2;
            case "range" -> 3;
            default -> 0;
        };
    }

    private ExtraAnimationClassify actionClass(ExtraAnimationClassify raw) throws IOException {
        if (in != null) raw = new ExtraAnimationClassify();
        String id = name(raw.id, false, "action classification id");
        actionMappings(raw.extras);
        if (in != null) raw.id = id;
        return raw;
    }

    private void actionMappings(Map<String, String> values) throws IOException {
        int size = items(values.size(), 2, MAP_ENTRY_BYTES, "action mappings");
        if (in == null) {
            for (var entry : values.entrySet()) {
                actionId(entry.getKey());
                text(entry.getValue(), MAX_NAME_BYTES);
            }
        } else {
            for (int i = 0; i < size; i++) {
                add(values, actionId(null), text(null, MAX_NAME_BYTES), "action id");
            }
        }
    }

    private String actionId(String value) throws IOException {
        // These keys also name display entries. Empty and dot keys have no path semantics here.
        return checkNameCharacters(text(value, MAX_NAME_BYTES), "action id");
    }

    private RawSubEntity subEntity(RawSubEntity raw) throws IOException {
        if (in != null) raw = new RawSubEntity();
        int size = items(raw.matchIds == null ? 0 : raw.matchIds.length, 2, 32, "subentity match ids");
        List<String> matchIds = in == null ? null : new ArrayList<>(Math.min(size, INITIAL_LIST_CAPACITY));
        for (int i = 0; i < size; i++) {
            String id = name(in == null ? raw.matchIds[i] : null, false, "subentity match id");
            if (!registryId(id)) throw invalid("invalid subentity registry identifier");
            if (in != null) matchIds.add(id);
        }
        long previousFaces = scanFaces;
        RawGeometry model = flag(raw.model != null) ? geometry(raw.model, 3) : null;
        Map<String, RawTexture> textures = textures(raw.textures, false, scanFaces - previousFaces);
        if (model == null || textures.isEmpty()) throw invalid("incomplete attachment model");
        Map<String, RawAnimationFile> files = animationFiles(raw.animationFiles);
        List<RawAnimationControllerFile> controllerFiles = controllers(raw.animationControllerFiles);
        if (in != null) {
            raw.matchIds = matchIds.toArray(String[]::new);
            raw.model = model;
            raw.textures = textures;
            raw.animationFiles = files;
            raw.animationControllerFiles = controllerFiles;
        }
        return raw;
    }

    /** Registry paths may be namespaced and may name tag references. */
    private static boolean registryId(String value) {
        int start = value.startsWith("#") ? 1 : 0;
        int colon = value.indexOf(':', start);
        int path = colon < 0 ? start : colon + 1;
        if (path == value.length()) return false;
        for (int i = start; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (i == colon || ch == '_' || ch == '-' || ch == '.' || (ch == '/' && i >= path)
                    || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) continue;
            return false;
        }
        return true;
    }

    private void dataFiles(Map<String, RawDataFile> values, boolean function) throws IOException {
        String label = function ? "function file" : "sound file";
        int size = items(values.size(), function ? 3 : 7, 176, label + " count");
        if (out != null) {
            for (var entry : values.entrySet()) {
                name(entry.getKey(), false, label + " name");
                dataFile(entry.getValue().data, function);
            }
        } else {
            for (int i = 0; i < size; i++) {
                String key = name(null, false, label + " name");
                add(values, key, new RawDataFile("", dataFile(null, function)), label + " name");
            }
        }
    }

    private byte[] dataFile(byte[] data, boolean function) throws IOException {
        if (out != null && data == null) throw invalid("missing local asset data");
        int size = count(data == null ? 0 : data.length,
                function ? LookPackageExpression.MAX_ITEM_BYTES : MAX_SOUND_BYTES, 1,
                function ? "function source bytes" : "sound bytes");
        if (function) {
            spendText(size, true);
            if (validating) {
                textReader.read(in, size, false);
                return null;
            }
            if (in != null) data = readBytes(size);
            try {
                StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data));
            } catch (CharacterCodingException e) {
                throw invalid("invalid UTF-8");
            }
            if (out != null) out.write(data);
            return data;
        }
        if (size < 4) throw rejected(Problem.AUDIO, "truncated Ogg asset");
        soundBytes += size;
        if (soundBytes > profile.maxTotalSoundBytes) throw invalid("total sound byte limit exceeded");
        spendResources(2L * size, "sound bytes");
        // v17 observers enforce a shorter duration even for low-rate Vorbis. Check one
        // bounded track at a time for that profile; never retain its data during verification.
        if (out != null) {
            checkSound(data);
            out.write(data);
            return data;
        }
        if (validating && profile == LookPackage.Profile.V17) {
            checkSound(readBytes(size));
            return null;
        }
        byte[] sound = mediaBytes(size);
        if (materialize) checkSound(sound);
        return sound;
    }

    private void checkSound(byte[] data) throws IOException {
        try {
            if (profile == LookPackage.Profile.V17) ModelOggTrack.checkV17(data);
            else ModelOggTrack.check(data);
        } catch (IOException e) {
            throw rejected(Problem.AUDIO, "invalid or out-of-bounds Ogg stream");
        }
    }

    private void languageFiles(Map<String, RawLanguageFile> values) throws IOException {
        int size = items(values.size(), 2, MAP_ENTRY_BYTES, "locales");
        if (out != null) {
            for (var entry : values.entrySet()) {
                metadataText(entry.getKey(), MAX_LOCALE_BYTES, true);
                translations(entry.getValue().data);
            }
        } else {
            Set<String> locales = new HashSet<>();
            for (int i = 0; i < size; i++) {
                String locale = metadataText(null, MAX_LOCALE_BYTES, true);
                if (!locales.add(locale)) throw invalid("duplicate locale");
                Map<String, String> entries = translations(Map.of());
                if (materialize) values.put(locale, new RawLanguageFile("", entries));
            }
        }
    }

    private Map<String, String> translations(Map<String, String> values) throws IOException {
        int size = items(values.size(), 2, MAP_ENTRY_BYTES, "translations per locale");
        if (out != null) {
            for (var entry : values.entrySet()) {
                metadataText(entry.getKey(), MAX_METADATA_KEY_BYTES, true);
                metadataText(entry.getValue(), MAX_METADATA_TEXT_BYTES, false);
            }
            return values;
        }
        Map<String, String> entries = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            String key = metadataText(null, MAX_METADATA_KEY_BYTES, true);
            String value = metadataText(null, MAX_METADATA_TEXT_BYTES, false);
            add(entries, key, value, "translation key");
        }
        return entries;
    }

    private RawGeometry geometry(RawGeometry raw, int type) throws IOException {
        if (in != null) raw = new RawGeometry();
        if (raw == null) throw invalid("missing main geometry");
        String identifier = name(orEmpty(raw.identifier), true, "geometry identifier");
        // Atlas dimensions describe authored UV space. Pixel allocation uses the texture's own dimensions.
        float width = number(raw.textureWidth, Float.MIN_NORMAL, profile.maxAtlasDimension, "geometry texture width");
        float height = number(raw.textureHeight, Float.MIN_NORMAL, profile.maxAtlasDimension, "geometry texture height");
        float boundsWidth = number(raw.visibleBoundsWidth, -profile.maxBounds, profile.maxBounds, "visible bounds width");
        float boundsHeight = number(raw.visibleBoundsHeight, -profile.maxBounds, profile.maxBounds, "visible bounds height");
        int offsets = count(raw.visibleBoundsOffset == null ? 0 : raw.visibleBoundsOffset.length, 3, 4, "bounds offsets");
        float[] offset = vector(raw.visibleBoundsOffset, offsets, "visible bounds offset", profile.maxBounds);
        // Two possibly empty names, six floats, and the cube count.
        List<RawBone> bones = list(raw.bones, profile.allowEmptyBoneName ? 27 : 28, BONE_BYTES, "bones", this::bone);
        checkParents(bones);
        if (in != null) {
            raw.modelType = type;
            raw.identifier = identifier;
            raw.textureWidth = width;
            raw.textureHeight = height;
            raw.visibleBoundsWidth = boundsWidth;
            raw.visibleBoundsHeight = boundsHeight;
            raw.visibleBoundsOffset = offset;
            raw.bones = bones;
        }
        return raw;
    }

    private RawBone bone(RawBone raw) throws IOException {
        if (in != null) raw = new RawBone();
        // An unnamed bone is real geometry. An empty parent is always the root sentinel,
        // never a reference to that bone (see checkParents and the local mesh mapper).
        String name = boneName(text(raw.name, MAX_NAME_BYTES), "bone name", profile.allowEmptyBoneName);
        String parent = profile == LookPackage.Profile.V17 ? name(orEmpty(raw.parentName), true, "parent bone")
                : checkNameCharacters(text(orEmpty(raw.parentName), MAX_NAME_BYTES), "parent bone");
        float[] pivot = vector(raw.pivot, 3, "bone pivot", profile.maxBonePivot);
        float[] rotation = vector(raw.rotation, 3);
        List<RawCube> boneCubes = list(raw.cubes, Integer.MAX_VALUE, 1, CUBE_BYTES, "cubes", !validating, this::cube);
        if (in != null) {
            raw.name = name;
            raw.parentName = parent;
            raw.pivot = pivot;
            raw.rotation = rotation;
            raw.cubes = boneCubes;
        }
        return raw;
    }

    private RawCube cube(RawCube raw) throws IOException {
        List<RawFace> cubeFaces = list(raw == null ? null : raw.faces, MAX_FACES_PER_CUBE, FACE_BYTES,
                FACE_RESOURCE_BYTES, "cube faces", !validating, this::face);
        if (in != null) {
            if (validating) return null;
            raw = new RawCube();
            raw.faces = cubeFaces;
        }
        return raw;
    }

    private RawFace face(RawFace raw) throws IOException {
        scanFaces++;
        if (validating) {
            in.readFully(faceScratch.array());
            for (int i = 0; i < FACE_BYTES; i += Float.BYTES) {
                checkNumber(faceScratch.getFloat(i), -MAX_COORDINATE, MAX_COORDINATE, "numeric value");
            }
            return null;
        }
        if (in != null) raw = new RawFace();
        if (raw.positions.length != 4) throw invalid("invalid face positions");
        float[] normal = vector(raw.normal, 3);
        for (int i = 0; i < 4; i++) {
            float[] position = vector(raw.positions[i], 3);
            if (in != null) raw.positions[i] = position;
        }
        float[] u = vector(raw.u, 4);
        float[] v = vector(raw.v, 4);
        if (in != null) {
            raw.normal = normal;
            raw.u = u;
            raw.v = v;
        }
        return raw;
    }

    private static void checkParents(List<RawBone> bones) throws IOException {
        Map<String, String> parents = new HashMap<>();
        for (RawBone bone : bones) add(parents, bone.name, orEmpty(bone.parentName), "bone name");
        for (String bone : parents.keySet()) {
            String ancestor = bone;
            for (int depth = 0; !ancestor.isEmpty() && parents.containsKey(ancestor); depth++) {
                if (depth >= MAX_BONE_DEPTH) throw invalid("cyclic or overly deep bone hierarchy");
                ancestor = parents.get(ancestor);
            }
        }
    }

    private Map<String, RawTexture> textures(Map<String, RawTexture> values, boolean required, long geometryFaces) throws IOException {
        // Encounter order affects the fallback texture and texture indices in the mapper.
        int count = items(values.size(), 9, 384, "textures");
        if (required && count == 0) throw invalid("missing player texture");
        if (out != null) {
            Set<String> names = new HashSet<>();
            for (RawTexture raw : values.values()) {
                if (!names.add(raw.name)) throw invalid("duplicate texture name");
                texture(raw, geometryFaces);
            }
            return values;
        }
        Map<String, RawTexture> result = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            RawTexture raw = texture(null, geometryFaces);
            add(result, raw.name, raw, "texture name");
        }
        return result;
    }

    private RawTexture texture(RawTexture raw, long geometryFaces) throws IOException {
        if (in != null) raw = new RawTexture();
        String name = name(raw.name, false, "texture name");
        Pixels base = pixels(raw.width, raw.height, raw.imageFormat, raw.data, geometryFaces);
        Set<Integer> types = new HashSet<>();
        List<RawTexture.SubTexture> materials = list(raw.subTextures, 2, 7, 256, "material layers", true, sub -> {
            if (in != null) sub = new RawTexture.SubTexture();
            int type = choice(sub.specularType, 1, 2, "material layer type");
            if (!types.add(type)) throw invalid("duplicate material layer");
            Pixels material = pixels(sub.width, sub.height, sub.imageFormat, sub.data, 0);
            if (in != null) {
                sub.specularType = type;
                sub.width = material.width();
                sub.height = material.height();
                sub.data = material.data();
                sub.imageFormat = -1;
                sub.unknownFlag = 1;
            }
            return sub;
        });
        if (in != null) {
            raw.name = name;
            raw.width = base.width();
            raw.height = base.height();
            raw.data = base.data();
            raw.imageFormat = -1;
            raw.unknownFlag = 1;
            raw.subTextures = materials;
        }
        return raw;
    }

    private record Pixels(int width, int height, byte[] data) {}

    private Pixels pixels(int width, int height, int format, byte[] data, long geometryFaces) throws IOException {
        width = dimension(width);
        height = dimension(height);
        // Check in pixels before multiplying by four: a hostile width * height * 4
        // can even overflow a long. v17 additionally charged all pixels to its object budget.
        long area = (long) width * height;
        if (area > remaining.getAsInt() / 4) throw rejected(Problem.SIZE, "unpacked size limit exceeded");
        pixels += area;
        if (profile.maxTexturePixels > 0 && pixels > profile.maxTexturePixels) {
            throw rejected(Problem.TEXTURE, "total texture pixel limit exceeded");
        }
        int bytes = (int) (area * 4);
        if (profile.maxLocalTextureBytes > 0 && out != null && data != null) {
            localTextureBytes += data.length;
            if (localTextureBytes > profile.maxLocalTextureBytes) {
                throw rejected(Problem.TEXTURE, "total local texture byte limit exceeded");
            }
        }
        long prefixCells = ((width + 7L) / 8 + 1) * ((height + 7L) / 8 + 1);
        // The alpha scanner visits each base texture for each face and may walk UV edges.
        long scanWork = geometryFaces * (8 + (width + height) / 64);
        spendResources((profile.maxTexturePixels > 0 ? 13 * area : 0) + 16 * prefixCells + scanWork + 256,
                profile.maxTexturePixels > 0 ? "texture data" : "texture indexing");
        if (out != null) {
            LookPackageTextures.writeRgba(out, width, height, format, data, bytes);
            return new Pixels(width, height, null);
        }
        return new Pixels(width, height, mediaBytes(bytes));
    }

    private byte[] mediaBytes(int bytes) throws IOException {
        if (materialize) return readBytes(bytes);
        for (int left = bytes; left > 0;) {
            int batch = Math.min(left, transferBuffer.length);
            in.readFully(transferBuffer, 0, batch);
            left -= batch;
        }
        return null;
    }

    private byte[] readBytes(int size) throws IOException {
        byte[] result = new byte[size];
        in.readFully(result);
        return result;
    }

    private Map<String, RawAnimationFile> animationFiles(Map<String, RawAnimationFile> values) throws IOException {
        int count = items(values.size(), 3, 224, "animation files");
        if (out != null) {
            for (var entry : values.entrySet()) animationFile(entry.getKey(), entry.getValue());
            return values;
        }
        Map<String, RawAnimationFile> result = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            var file = animationFile(null, new RawAnimationFile());
            add(result, file.getKey(), file.getValue(), "animation file slot");
        }
        return result;
    }

    private Map.Entry<String, RawAnimationFile> animationFile(String key, RawAnimationFile raw) throws IOException {
        key = name(key, false, "animation file slot");
        int size = items(raw.animations.size(), 6, 384, "animations");
        if (in == null) {
            Set<String> names = new HashSet<>();
            for (RawAnimation animation : raw.animations.values()) {
                if (!names.add(animation.name)) throw invalid("duplicate animation name");
                animation(animation);
            }
        } else {
            for (int i = 0; i < size; i++) {
                RawAnimation animation = animation(null);
                add(raw.animations, animation.name, animation, "animation name");
            }
        }
        return Map.entry(key, raw);
    }

    private RawAnimation animation(RawAnimation raw) throws IOException {
        if (in != null) raw = new RawAnimation();
        String name = clipName(raw.name, false);
        // Bits 0–1 are the loop mode, bit 2 denotes indefinite duration,
        // and bits 3–4 select the blend weight type (0 absent, 1 float, 2 expression).
        int blendType = 0;
        if (out != null) {
            if (raw.loopMode < 0 || raw.loopMode > 3) throw invalid("invalid animation loop mode");
            if (raw.blendWeight instanceof String) blendType = 2;
            else if (raw.blendWeight instanceof Float) blendType = 1;
            else if (raw.blendWeight != null) throw invalid("unsupported animation value");
        }
        int flags = choice(raw.loopMode | bit(raw.length == Float.POSITIVE_INFINITY, 4) | (blendType << 3),
                0, 23, "animation flags");
        float length = (flags & 4) != 0 ? Float.POSITIVE_INFINITY
                : number(raw.length, 0f, profile.maxClipSeconds, "animation time");
        Object blend = switch (flags >>> 3) {
            case 1 -> number(raw.blendWeight instanceof Float value ? value : 0f,
                    -MAX_COORDINATE, MAX_COORDINATE, "animation value");
            case 2 -> expression((String) raw.blendWeight);
            default -> null;
        };
        List<RawBoneAnimation> channels = list(raw.boneAnimations, Integer.MAX_VALUE, 2, 256,
                "animation bones", !validating, this::boneAnimation);
        List<RawTimelineEvent> timeline = list(raw.timelineEvents, 5, 128, "timeline events", this::timeline);
        List<RawSoundEffect> sounds = list(raw.soundEffects, 5, 96, "animation sounds", this::soundEffect);
        if (in != null) {
            raw.name = name;
            raw.length = length;
            raw.loopMode = flags & 3;
            raw.blendWeight = blend;
            raw.boneAnimations = channels;
            raw.timelineEvents = timeline;
            raw.soundEffects = sounds;
        }
        return raw;
    }

    private RawTimelineEvent timeline(RawTimelineEvent raw) throws IOException {
        if (in != null) raw = new RawTimelineEvent();
        float timestamp = time(raw.timestamp);
        List<String> code = eventSources(raw.events);
        if (in != null) {
            raw.timestamp = timestamp;
            raw.events = code;
        }
        return raw;
    }

    private RawSoundEffect soundEffect(RawSoundEffect raw) throws IOException {
        if (in != null) raw = new RawSoundEffect();
        float timestamp = time(raw.timestamp);
        String name = soundName(raw.effectName);
        if (in != null) {
            raw.timestamp = timestamp;
            raw.effectName = name;
        }
        return raw;
    }

    private String soundName(String value) throws IOException {
        return name(orEmpty(value), true, "sound effect name");
    }

    private List<String> eventSources(List<String> values) throws IOException {
        return list(values, 1, 32, "event source items", !validating, this::expression);
    }

    private RawBoneAnimation boneAnimation(RawBoneAnimation raw) throws IOException {
        String bone = animatedBoneName(raw == null ? null : raw.boneName);
        int present = choice(raw == null ? 0 : bit(!raw.rotation.isEmpty(), 1)
                | bit(!raw.position.isEmpty(), 2) | bit(!raw.scale.isEmpty(), 4), 0, 7, "animation channel flags");
        var rotation = (present & 1) != 0 ? channel(raw == null ? null : raw.rotation) : null;
        var position = (present & 2) != 0 ? channel(raw == null ? null : raw.position) : null;
        var scale = (present & 4) != 0 ? channel(raw == null ? null : raw.scale) : null;
        if (materialize) {
            raw = new RawBoneAnimation();
            raw.boneName = bone;
            if (rotation != null) raw.rotation = rotation;
            if (position != null) raw.position = position;
            if (scale != null) raw.scale = scale;
        }
        return raw;
    }

    // These identifiers are interned when the decoded model is assembled. Reject a look that
    // cannot fit even in an empty published string pool, independently of an observer's history.
    private String structuralName(String name) throws IOException {
        if (!name.isEmpty() && !structuralNames.contains(name)) {
            int chars = structuralNameChars + name.length();
            if (!StringPool.fitsPublishedBudget(structuralNames.size() + 1, chars)) {
                throw rejected(Problem.RESOURCE, "decoded model identifiers exceed the renderer's string budget");
            }
            spendResources(80, "model identifiers");
            structuralNames.add(name);
            structuralNameChars = chars;
        }
        return name;
    }

    private String boneName(String value, String field, boolean allowEmpty) throws IOException {
        // Bone identifiers are literal map keys, not filesystem paths.
        return structuralName(allowEmpty ? checkNameCharacters(value, field) : checkName(value, false, field));
    }

    // Even tokens carry a literal UTF-8 byte count. Odd tokens carry a backward reference.
    // After the table fills, new names are still accepted as literals.
    private String animatedBoneName(String name) throws IOException {
        if (in != null) {
            int token = readVarint();
            if ((token & 1) != 0) {
                int index = token >>> 1;
                if (index >= readBoneNames.size()) throw invalid("invalid animated bone name reference");
                return readBoneNames.get(index);
            }
            int length = token >>> 1;
            if (length > MAX_NAME_BYTES) throw invalid("invalid text length");
            requireBytes(length);
            spendText(length, false);
            name = boneName(textReader.read(in, length, true), "animated bone name", profile.allowEmptyBoneName);
            if (readBoneNames.size() < MAX_BONE_NAME_REFS) readBoneNames.add(name);
            return name;
        }
        Integer ref = writtenBoneNames.get(name);
        if (ref != null) {
            writeVarint((ref << 1) | 1);
        } else {
            boneName(name, "animated bone name", profile.allowEmptyBoneName);
            writeText(name, MAX_NAME_BYTES, false, true);
            if (writtenBoneNames.size() < MAX_BONE_NAME_REFS) writtenBoneNames.put(name, writtenBoneNames.size());
        }
        return name;
    }

    private void spendKeyResources(long bytes) throws IOException {
        long extra = Math.min(keyAllowance, bytes);
        keyAllowance -= extra;
        spendResources(bytes - extra, "keyframes");
    }

    private List<RawKeyframe> channel(List<RawKeyframe> values) throws IOException {
        int size = count(in == null ? values.size() : 0, Integer.MAX_VALUE, 6, "keyframes");
        spendKeyResources((long) size * KEYFRAME_BYTES);
        if (size == 0) throw invalid("empty marked animation channel");
        List<RawKeyframe> channel = materialize ? new ArrayList<>(Math.min(size, INITIAL_LIST_CAPACITY)) : values;
        var writeFrames = out == null ? null : values.iterator();
        float previous = -1f;
        for (int i = 0; i < size; i++) {
            RawKeyframe frame = writeFrames != null ? writeFrames.next() : null;
            float timestamp = time(frame == null ? 0 : frame.timestamp);
            if (timestamp < previous) throw invalid("unordered keyframes");
            previous = timestamp;
            RawKeyframe decoded = keyframe(frame, timestamp);
            if (materialize) channel.add(decoded);
        }
        return channel;
    }

    private RawKeyframe keyframe(RawKeyframe raw, float timestamp) throws IOException {
        int flags;
        if (out != null) {
            if (raw.interpolationMode < 0 || raw.interpolationMode > 2) throw invalid("invalid keyframe interpolation");
            flags = raw.interpolationMode | (raw.hasPreData ? 4 : 0);
            out.writeByte(flags);
        } else {
            flags = in.readUnsignedByte();
            if (flags > 6 || (flags & 3) == 3) throw invalid("invalid keyframe flags");
        }
        boolean hasPre = (flags & 4) != 0;
        if (hasPre) spendKeyResources(PRE_VECTOR_BYTES);
        Object[] post = values(raw == null ? null : raw.postData);
        Object[] pre = hasPre ? values(raw == null ? null : raw.preData) : null;
        if (!materialize) return null;
        var decoded = new RawKeyframe(post, pre);
        decoded.timestamp = timestamp;
        decoded.interpolationMode = flags & 3;
        return decoded;
    }

    /** Components are float, expression, exact +0, or exact +1, in vector order. */
    private Object[] values(Object[] data) throws IOException {
        int mask = 0;
        if (out != null) {
            if (data == null || data.length != 3) throw invalid("invalid keyframe vector");
            for (int i = 0; i < 3; i++) {
                int type;
                if (data[i] instanceof String) {
                    type = 1;
                } else if (data[i] instanceof Float value) {
                    int bits = Float.floatToRawIntBits(value);
                    type = bits == 0 ? 2 : bits == 0x3f800000 ? 3 : 0;
                } else {
                    throw invalid("unsupported animation value");
                }
                mask |= type << (2 * i);
            }
            out.writeByte(mask);
        } else {
            mask = in.readUnsignedByte();
            if (mask > 0x3f) throw invalid("invalid keyframe vector mask");
            if (materialize) data = new Object[3];
        }
        for (int i = 0; i < 3; i++) {
            int type = (mask >>> (2 * i)) & 3;
            if (type == 1) {
                String source = expression(out != null ? (String) data[i] : null);
                if (materialize) data[i] = source;
            } else {
                float value = switch (type) {
                    case 2 -> 0f;
                    case 3 -> 1f;
                    default -> number(out != null ? (Float) data[i] : 0f,
                            -profile.maxChannelValue, profile.maxChannelValue, "animation value");
                };
                if (materialize) data[i] = switch (type) {
                    case 2 -> ZERO;
                    case 3 -> ONE;
                    default -> Float.valueOf(value);
                };
            }
        }
        return data;
    }

    private List<RawAnimationControllerFile> controllers(List<RawAnimationControllerFile> values) throws IOException {
        return list(values, 1, 192, "controller files", this::controllerFile);
    }

    private RawAnimationControllerFile controllerFile(RawAnimationControllerFile raw) throws IOException {
        if (in != null) raw = new RawAnimationControllerFile();
        int count = items(raw.controllers.size(), 4, 256, "controllers");
        if (in == null) {
            Set<String> names = new HashSet<>();
            for (RawAnimationController controller : raw.controllers.values()) {
                if (!names.add(controller.animationName)) throw invalid("duplicate controller name");
                controller(controller);
            }
        } else {
            for (int i = 0; i < count; i++) {
                RawAnimationController controller = controller(null);
                add(raw.controllers, controller.animationName, controller, "controller name");
            }
        }
        return raw;
    }

    private RawAnimationController controller(RawAnimationController raw) throws IOException {
        if (in != null) raw = new RawAnimationController();
        String controllerName = name(raw.animationName, false, "controller name");
        String initial = name(orEmpty(raw.initialState), true, "initial state");
        structuralName(initial.isEmpty() ? "default" : initial);
        List<RawControllerState> list = list(raw.states, 8, 384, "controller states", this::state);
        Set<String> names = new HashSet<>();
        for (RawControllerState state : list) {
            if (!names.add(state.name)) throw invalid("duplicate controller state");
        }
        // Undefined initial states and transition destinations are inert in the runtime.
        // Keep the names verbatim so an unresolved transition retains its ordering.
        if (in != null) {
            raw.animationName = controllerName;
            raw.initialState = initial;
            raw.states = list;
        }
        return raw;
    }

    private RawControllerState state(RawControllerState raw) throws IOException {
        if (in != null) raw = new RawControllerState();
        String name = structuralName(name(raw.name, false, "controller state name"));
        List<Map.Entry<String, String>> animations = list(raw.animations, 2, 96, "state animations", !validating, entry -> edge(entry, false));
        List<Map.Entry<String, String>> transitions = list(raw.transitions, 2, 96, "state transitions", !validating, entry -> edge(entry, true));
        List<String> onEntry = eventSources(raw.onEntry);
        List<String> onExit = eventSources(raw.onExit);
        List<String> sounds = list(raw.soundEffects, 1, 32, "controller sounds", !validating, this::soundName);
        int flags = choice(bit(raw.blendViaShortestPath, 1)
                | bit(Float.floatToRawIntBits(raw.blendTransitionValue) != 0, 2)
                | bit(!raw.blendTransitions.isEmpty(), 4), 0, 7, "state blend flags");
        float blend = (flags & 2) != 0 ? time(raw.blendTransitionValue) : 0f;
        int size = (flags & 4) != 0 ? items(raw.blendTransitions.size(), 8, 112, "state blend curve points") : 0;
        if ((flags & 4) != 0 && size < 2) throw invalid("a state blend curve requires at least two points");
        if (in == null) {
            float previous = -1f;
            for (var entry : raw.blendTransitions.entrySet()) {
                previous = curveTime(entry.getKey(), previous);
                coordinate(entry.getValue());
            }
        } else {
            raw.name = name;
            raw.animations = animations;
            raw.transitions = transitions;
            raw.onEntry = onEntry;
            raw.onExit = onExit;
            raw.soundEffects = sounds;
            raw.blendTransitionValue = blend;
            raw.blendViaShortestPath = (flags & 1) != 0;
            float previous = -1f;
            for (int i = 0; i < size; i++) {
                previous = curveTime(0, previous);
                raw.blendTransitions.put(previous, coordinate(0));
            }
        }
        return raw;
    }

    private float curveTime(float value, float previous) throws IOException {
        value = time(value);
        if (value <= previous) throw invalid("unordered blend curve points");
        return value;
    }

    private Map.Entry<String, String> edge(Map.Entry<String, String> entry, boolean transition) throws IOException {
        String key = entry == null ? null : entry.getKey();
        String target = transition ? name(key, true, "controller target") : clipName(key, true);
        if (transition) structuralName(target);
        String condition = expression(entry == null ? null : entry.getValue());
        return materialize ? Map.entry(target, condition) : entry;
    }

    private String expression(String value) throws IOException {
        return text(value, LookPackageExpression.MAX_ITEM_BYTES, true);
    }

    private int dimension(int value) throws IOException {
        if (in != null) value = readVarint();
        if (value < 1 || value > profile.maxTextureDimension) {
            throw rejected(Problem.TEXTURE, "texture dimensions are out of bounds");
        }
        if (out != null) writeVarint(value);
        return value;
    }

    private static int bit(boolean set, int mask) {
        return set ? mask : 0;
    }

    private boolean flag(boolean value) throws IOException {
        return choice(value ? 1 : 0, 0, 1, "boolean") != 0;
    }

    private int choice(int value, int min, int max, String field) throws IOException {
        if (in != null) value = in.readUnsignedByte();
        if (value < min || value > max) throw invalid("invalid " + field);
        if (out != null) out.writeByte(value);
        return value;
    }

    private float[] vector(float[] values, int size) throws IOException {
        return vector(values, size, "numeric value", MAX_COORDINATE);
    }

    private float[] vector(float[] values, int size, String field, float limit) throws IOException {
        if (in != null) {
            requireBytes(4L * size);
            if (values == null) values = new float[size];
        } else if (size != 0 && (values == null || values.length != size)) {
            throw invalid("invalid vector length");
        }
        for (int i = 0; i < size; i++) {
            float value = number(values[i], -limit, limit, field);
            if (in != null) values[i] = value;
        }
        return values;
    }

    private float coordinate(float value) throws IOException {
        return number(value, -MAX_COORDINATE, MAX_COORDINATE, "numeric value");
    }

    private float time(float value) throws IOException {
        return number(value, 0f, MAX_TIME, "animation time");
    }

    private float number(float value, float min, float max, String field) throws IOException {
        if (in != null) value = in.readFloat();
        checkNumber(value, min, max, field);
        if (out != null) out.writeFloat(value);
        return value;
    }

    private static void checkNumber(float value, float min, float max, String field) throws IOException {
        if (!Float.isFinite(value) || value < min || value > max) throw LookPackage.numeric(field);
    }

    private String clipName(String value, boolean allowEmpty) throws IOException {
        if (!profile.extendedClipNames) return name(value, allowEmpty, "animation name");
        // Clip lookups are internal map keys. Validate tabs like spaces, but never rewrite the key.
        String clip = text(value, MAX_NAME_BYTES);
        checkName(clip.replace('\t', ' '), allowEmpty, "animation name");
        return clip;
    }

    private String name(String value, boolean allowEmpty, String field) throws IOException {
        return checkName(text(value, MAX_NAME_BYTES), allowEmpty, field);
    }

    private static String checkName(String value, boolean allowEmpty, String field) throws IOException {
        if (value == null || (!allowEmpty && value.isBlank()) || value.equals(".") || value.equals("..")) {
            throw invalid("invalid " + field);
        }
        return checkNameCharacters(value, field);
    }

    private static String checkNameCharacters(String value, String field) throws IOException {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) throw invalid("invalid " + field);
        }
        return value;
    }

    private String text(String value, int max) throws IOException {
        return text(value, max, false);
    }

    private String text(String value, int max, boolean source) throws IOException {
        if (in != null) {
            int length = count(0, max, 1, "text bytes");
            spendText(length, source);
            return textReader.read(in, length, !(source && validating));
        }
        writeText(value, max, source, false);
        return value;
    }

    private String metadataText(String value, int max, boolean retainForValidation) throws IOException {
        int length = count(out == null ? 0 : encodeText(value, max), max, 1, "metadata text bytes");
        spendText(length, false);
        if (in != null) return textReader.read(in, length, materialize || retainForValidation);
        out.write(textWriter.bytes.array(), 0, length);
        return value;
    }

    private int encodeText(String value, int max) throws IOException {
        if (value == null || value.length() > max) throw invalid("invalid text length");
        return textWriter.encode(value, max);
    }

    private void writeText(String value, int max, boolean source, boolean boneLiteral) throws IOException {
        int length = encodeText(value, max);
        if (boneLiteral) {
            writeVarint(length << 1);
            requireBytes(length);
        } else {
            count(length, max, 1, "text bytes");
        }
        spendText(length, source);
        out.write(textWriter.bytes.array(), 0, length);
    }

    private void spendText(int length, boolean source) throws IOException {
        if (source) {
            // Runtime parsing also builds tokens and values. Empty sources still have a fixed cost.
            sources.spend(length);
            spendResources(96L + 16L * length, "expression source");
        } else if (length != 0) {
            // Nonempty Strings retain an object header and up to two bytes per UTF-8 byte.
            spendResources(48L + 2L * length, "text");
        }
    }

    /** Strict UTF-8 encoding with reusable, frame-local scratch storage. */
    private static final class TextWriter {
        private ByteBuffer bytes = ByteBuffer.allocate(MAX_NAME_BYTES);
        private final CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder();

        int encode(String value, int max) throws IOException {
            if (bytes.capacity() < value.length()) bytes = ByteBuffer.allocate(value.length());
            bytes.clear().limit(Math.min(bytes.capacity(), max));
            encoder.reset();
            CharBuffer input = CharBuffer.wrap(value);
            while (true) {
                var result = encoder.encode(input, bytes, true);
                if (result.isUnderflow()) return bytes.position();
                if (result.isError()) throw invalid("invalid UTF-8");
                if (bytes.limit() == max) throw invalid("text bytes limit exceeded");
                // UTF-16 length is a lower bound for UTF-8. Grow only if encoding needs more room.
                var grown = ByteBuffer.allocate(Math.min(bytes.capacity() * 2, max));
                grown.put(bytes.flip());
                bytes = grown;
            }
        }
    }

    /** Strict UTF-8 decoding with frame-local scratch storage. */
    private static final class TextReader {
        private ByteBuffer bytes = ByteBuffer.allocate(MAX_NAME_BYTES);
        private CharBuffer chars = CharBuffer.allocate(MAX_NAME_BYTES);
        private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();

        String read(DataInputStream in, int length, boolean retain) throws IOException {
            if (length == 0) return "";
            if (bytes.capacity() < length) {
                bytes = ByteBuffer.allocate(length);
                // Each UTF-8 byte produces at most one UTF-16 code unit.
                chars = CharBuffer.allocate(length);
            }
            in.readFully(bytes.array(), 0, length);
            bytes.clear().limit(length);
            chars.clear();
            decoder.reset();
            if (!decoder.decode(bytes, chars, true).isUnderflow()) throw invalid("invalid UTF-8");
            return retain ? new String(chars.array(), 0, chars.position()) : "";
        }
    }

    // The lower bound covers a complete element in its shortest permitted representation.
    private int count(int value, int max, int minimumElementBytes, String field) throws IOException {
        if (in != null) value = readVarint();
        if (value < 0 || value > max) throw invalid(field + " limit exceeded");
        if (out != null) writeVarint(value);
        requireBytes((long) value * minimumElementBytes);
        return value;
    }

    private int readVarint() throws IOException {
        int value = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            int next = in.readUnsignedByte();
            if (shift == 28 && next > 7) throw invalid("nonnegative varint overflow");
            value |= (next & 0x7f) << shift;
            if (next < 128) {
                if (shift != 0 && next == 0) throw invalid("noncanonical varint");
                return value;
            }
        }
        throw invalid("nonnegative varint overflow");
    }

    private void writeVarint(int value) throws IOException {
        while (value >= 128) {
            out.writeByte((value & 0x7f) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    private void requireBytes(long bytes) throws IOException {
        if (bytes > remaining.getAsInt()) throw rejected(Problem.SIZE, "unpacked size limit exceeded");
    }

    private int items(int value, int minimumElementBytes, int elementResourceBytes, String field) throws IOException {
        return items(value, Integer.MAX_VALUE, minimumElementBytes, elementResourceBytes, field);
    }

    private int items(int value, int max, int minimumElementBytes, int elementResourceBytes, String field) throws IOException {
        int size = count(value, max, minimumElementBytes, field);
        spendResources((long) size * elementResourceBytes, field);
        return size;
    }

    private void requireResources(long bytes, String field) throws IOException {
        if (bytes > resourceBytes) throw rejected(Problem.RESOURCE, "decoded resource budget exceeded at " + field);
    }

    private void spendResources(long bytes, String field) throws IOException {
        requireResources(bytes, field);
        resourceBytes -= bytes;
    }

    private <T> List<T> list(List<T> values, int minBytes, int resourceBytes, String label, Element<T> element) throws IOException {
        return list(values, minBytes, resourceBytes, label, true, element);
    }

    private <T> List<T> list(List<T> values, int minBytes, int resourceBytes, String label, boolean retain, Element<T> element) throws IOException {
        return list(values, Integer.MAX_VALUE, minBytes, resourceBytes, label, retain, element);
    }

    private <T> List<T> list(List<T> values, int max, int minBytes, int resourceBytes, String label, boolean retain, Element<T> element) throws IOException {
        int count = items(in == null ? values.size() : 0, max, minBytes, resourceBytes, label);
        if (in == null) {
            for (T value : values) element.transfer(value);
            return values;
        }
        if (!retain) {
            for (int i = 0; i < count; i++) element.transfer(null);
            return List.of();
        }
        // The wire budget is a ceiling, not proof that the claimed elements exist in a truncated frame.
        List<T> result = new ArrayList<>(Math.min(count, INITIAL_LIST_CAPACITY));
        for (int i = 0; i < count; i++) result.add(element.transfer(null));
        return result;
    }

    private static <K, V> void add(Map<K, V> map, K key, V value, String label) throws IOException {
        if (map.putIfAbsent(key, value) != null) throw invalid("duplicate " + label);
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @FunctionalInterface
    private interface Element<T> {
        T transfer(T value) throws IOException;
    }
}
