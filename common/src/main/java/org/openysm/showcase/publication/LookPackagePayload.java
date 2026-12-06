package org.openysm.showcase.publication;

import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;
import org.openysm.showcase.publication.LookPackage.Problem;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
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
import static org.openysm.showcase.publication.LookPackageTextures.MAX_DIMENSION;

/** The v3 body. Keep the reader and writer on the same field walk. */
final class LookPackagePayload {
    private static final int MAX_NAME_BYTES = 256;
    private static final int MAX_BONES = 2048;
    private static final int MAX_BONE_DEPTH = 64;
    private static final int MAX_CUBES = 16384;
    private static final int MAX_FACES = 65536;
    private static final int FACE_BYTES = (3 + 4 * 3 + 2 * 4) * Float.BYTES;
    private static final int MAX_TEXTURES = 32;
    private static final long MAX_PIXELS = 16L * 1024 * 1024;
    private static final int MAX_ANIMATIONS = 2048;
    private static final int MAX_BONE_ANIMATIONS = 32768;
    private static final int MAX_BONE_NAME_REFS = 1024;
    private static final int BONE_NAME_REFERENCE = 0x8000;
    private static final int MAX_KEYFRAMES = 131072;
    private static final int MAX_CONTROLLERS = 256;
    private static final int MAX_STATES = 2048;
    private static final int MAX_CONTROLLER_EDGES = 8192;
    private static final int MAX_EVENTS = 8192;
    private static final int MAX_ACTION_MAPPINGS = 1024;
    private static final int MAX_SOUND_BYTES = 4 * 1024 * 1024;
    private static final int MAX_TOTAL_SOUND_BYTES = 8 * 1024 * 1024;
    private static final float MAX_COORDINATE = 65536f;
    private static final float MAX_CHANNEL_VALUE = 1_000_000f;
    private static final float MAX_TIME = 86400f;
    private static final Set<String> ANIMATION_FILES = Set.of("main", "arm", "extra", "tac", "arrow", "carryon", "parcool", "swem",
            "slashblade", "tlm", "fp.arm", "fp_arm", "immersive_melodies", "irons_spell_books");

    private final DataInputStream in;
    private final DataOutputStream out;
    private final IntSupplier remaining;
    private final boolean materialize;
    private final boolean validating;
    private final byte[] transferBuffer;
    private final TextReader textReader;
    private final ByteBuffer faceScratch;
    private final Map<String, Integer> writtenBoneNames;
    private final List<String> readBoneNames;
    private long pixels, localTextureBytes;
    private final LookPackageExpression sources = new LookPackageExpression();
    private int bones, cubes, faces, textureCount, animations, boneAnimations, keyframes, controllers, states, edges;
    private int events, actionMappings, soundBytes, forms, formOptions;

    private LookPackagePayload(DataInputStream in, DataOutputStream out, IntSupplier remaining, boolean materialize) {
        this.in = in;
        this.out = out;
        this.remaining = remaining;
        this.materialize = materialize;
        this.validating = in != null && !materialize;
        transferBuffer = validating ? new byte[8192] : null;
        textReader = in == null ? null : new TextReader();
        faceScratch = validating ? ByteBuffer.allocate(FACE_BYTES) : null;
        writtenBoneNames = out == null ? null : new HashMap<>();
        readBoneNames = in == null ? null : new ArrayList<>();
    }

    static void write(DataOutputStream out, IntSupplier remaining, RawYsmModel model) throws IOException {
        try {
            new LookPackagePayload(null, out, remaining, false).model(model);
        } catch (NullPointerException | IllegalArgumentException e) {
            throw new IOException("Look package: invalid local model", e);
        }
    }

    static RawYsmModel read(DataInputStream in, IntSupplier remaining, boolean materialize) throws IOException {
        return new LookPackagePayload(in, null, remaining, materialize).model(new RawYsmModel());
    }

    private RawYsmModel model(RawYsmModel model) throws IOException {
        properties(model.properties);
        RawMainEntity entity = model.mainEntity;
        RawGeometry main = geometry(entity.mainModel, 1);
        RawGeometry arm = flag(entity.armModel != null) ? geometry(entity.armModel, 2) : null;
        Map<String, RawTexture> textures = textures(entity.textures, true);
        Map<String, RawAnimationFile> files = animationFiles(entity.animationFiles, true);
        List<RawAnimationControllerFile> controllerFiles = controllers(entity.animationControllerFiles);
        List<RawSubEntity> vehicles = list(model.vehicles, 16, 17, "vehicles", this::subEntity);
        List<RawSubEntity> projectiles = list(model.projectiles, 16, 17, "projectiles", this::subEntity);
        dataFiles(model.functionFiles, true);
        dataFiles(model.soundFiles, false);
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
        boolean renderLayersFirst = flag(properties.renderLayersFirst);
        boolean allCutout = flag(properties.allCutout);
        boolean mergeMultiline = flag(properties.mergeMultilineExpr);
        actionMappings(properties.extraAnimations);
        List<ExtraAnimationClassify> classes = list(properties.extraAnimationClassifies, 64, 9,
                "action classifications", this::actionClass);
        Set<String> ids = new HashSet<>();
        for (ExtraAnimationClassify actionClass : classes) {
            if (!ids.add(actionClass.id)) throw invalid("duplicate action classification id");
        }
        // Match the installed model's last definition for a repeated button ID.
        Map<String, ExtraAnimationButton> byId = new LinkedHashMap<>();
        if (out != null) {
            if (properties.extraAnimationButtons.size() > LookPackage.MAX_FORM_BUTTONS) throw invalid("form button limit exceeded");
            for (ExtraAnimationButton button : properties.extraAnimationButtons) byId.put(orEmpty(button.id), button);
        }
        List<ExtraAnimationButton> buttons = list(new ArrayList<>(byId.values()), LookPackage.MAX_FORM_BUTTONS, 8,
                "form buttons", this::formButton);
        ids.clear();
        for (ExtraAnimationButton button : buttons) {
            if (!ids.add(orEmpty(button.id))) throw invalid("duplicate form button id");
        }
        if (in != null) {
            properties.extraAnimationButtons = buttons;
            properties.widthScale = widthScale;
            properties.heightScale = heightScale;
            properties.defaultTexture = defaultTexture;
            properties.renderLayersFirst = renderLayersFirst;
            properties.allCutout = allCutout;
            properties.mergeMultilineExpr = mergeMultiline;
            properties.extraAnimationClassifies = classes;
        }
    }

    private ExtraAnimationButton formButton(ExtraAnimationButton raw) throws IOException {
        if (in != null) raw = new ExtraAnimationButton();
        String id = text(orEmpty(raw.id), LookPackage.MAX_FORM_ID_BYTES);
        if (!LookPackage.validFormId(id)) throw invalid("invalid form button id");
        List<ConfigForm> recognized = out == null ? List.of() : raw.forms.stream()
                .filter(form -> formType(form.type) != 0).toList();
        List<ConfigForm> definitions = list(recognized, LookPackage.MAX_FORMS_PER_BUTTON, 5,
                "button forms", this::form);
        if (in != null) {
            raw.id = id;
            raw.name = "";
            raw.description = "";
            raw.forms = definitions;
        }
        return raw;
    }

    private ConfigForm form(ConfigForm raw) throws IOException {
        if (++forms > 2048) throw invalid("total form limit exceeded");
        if (in != null) raw = new ConfigForm();
        int type = choice(formType(raw.type), 1, 3, "form type");
        String bound = expression(orEmpty(raw.defaultValue));
        if (in != null) {
            raw.type = switch (type) { case 1 -> "checkbox"; case 2 -> "radio"; default -> "range"; };
            raw.defaultValue = bound;
            raw.title = "";
            raw.description = "";
        }
        if (type == 2) {
            int size = count(raw.labels.size(), LookPackage.MAX_FORM_OPTIONS, 4, "radio options");
            if ((formOptions += size) > 8192) throw invalid("total radio option limit exceeded");
            if (out != null) {
                for (String source : raw.labels.values()) expression(orEmpty(source));
            } else {
                // The labels are only presentation metadata. Ordinal keys preserve the authored option order.
                for (int i = 0; i < size; i++) raw.labels.put(Integer.toString(i), expression(null));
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
        int size = count(values.size(), 256, 9, "action mappings");
        actionMappings += size;
        if (actionMappings > MAX_ACTION_MAPPINGS) throw invalid("total action mapping limit exceeded");
        if (in == null) {
            for (var entry : values.entrySet()) {
                name(entry.getKey(), false, "action id");
                text(entry.getValue(), MAX_NAME_BYTES);
            }
        } else {
            for (int i = 0; i < size; i++) {
                add(values, name(null, false, "action id"), text(null, MAX_NAME_BYTES), "action id");
            }
        }
    }

    private RawSubEntity subEntity(RawSubEntity raw) throws IOException {
        if (in != null) raw = new RawSubEntity();
        int size = count(raw.matchIds == null ? 0 : raw.matchIds.length, 64, 5, "subentity match ids");
        if (in != null) raw.matchIds = new String[size];
        for (int i = 0; i < size; i++) {
            String id = name(raw.matchIds[i], false, "subentity match id");
            if (!registryId(id)) throw invalid("invalid subentity registry identifier");
            if (in != null) raw.matchIds[i] = id;
        }
        RawGeometry model = flag(raw.model != null) ? geometry(raw.model, 3) : null;
        Map<String, RawTexture> textures = textures(raw.textures, false);
        Map<String, RawAnimationFile> files = animationFiles(raw.animationFiles, false);
        List<RawAnimationControllerFile> controllerFiles = controllers(raw.animationControllerFiles);
        if (in != null) {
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
        int size = count(values.size(), function ? 128 : 64, 9, label + " count");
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
            sources.spend(size);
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
        if (soundBytes > MAX_TOTAL_SOUND_BYTES) throw invalid("total sound byte limit exceeded");
        // The server streams encoded tracks. The clients check Ogg packet bounds before audio use.
        if (out != null) {
            LookPackageOgg.check(data);
            out.write(data);
            return data;
        }
        byte[] sound = mediaBytes(size);
        if (materialize) LookPackageOgg.check(sound);
        return sound;
    }

    private RawGeometry geometry(RawGeometry raw, int type) throws IOException {
        if (in != null) raw = new RawGeometry();
        if (raw == null) throw invalid("missing main geometry");
        String identifier = name(orEmpty(raw.identifier), true, "geometry identifier");
        float width = number(raw.textureWidth, Float.MIN_NORMAL, MAX_DIMENSION, "geometry texture width");
        float height = number(raw.textureHeight, Float.MIN_NORMAL, MAX_DIMENSION, "geometry texture height");
        float boundsWidth = coordinate(raw.visibleBoundsWidth);
        float boundsHeight = coordinate(raw.visibleBoundsHeight);
        int offsets = count(raw.visibleBoundsOffset == null ? 0 : raw.visibleBoundsOffset.length, 3, 4, "bounds offsets");
        float[] offset = vector(raw.visibleBoundsOffset, offsets);
        List<RawBone> bones = list(raw.bones, MAX_BONES, 37, "bones", this::bone);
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
        if (++bones > MAX_BONES) throw invalid("total bone limit exceeded");
        if (in != null) raw = new RawBone();
        String name = name(raw.name, false, "bone name");
        String parent = name(orEmpty(raw.parentName), true, "parent bone");
        float[] pivot = vector(raw.pivot, 3);
        float[] rotation = vector(raw.rotation, 3);
        List<RawCube> boneCubes = list(raw.cubes, MAX_CUBES, 4, "cubes", !validating, this::cube);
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
        if (++cubes > MAX_CUBES) throw invalid("total cube limit exceeded");
        List<RawFace> cubeFaces = list(raw == null ? null : raw.faces, 6, FACE_BYTES, "cube faces", !validating, this::face);
        if (in != null) {
            if (validating) return null;
            raw = new RawCube();
            raw.faces = cubeFaces;
        }
        return raw;
    }

    private RawFace face(RawFace raw) throws IOException {
        if (++faces > MAX_FACES) throw invalid("total face limit exceeded");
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
            for (int depth = 0; !ancestor.isEmpty(); depth++) {
                if (depth >= MAX_BONE_DEPTH) throw invalid("cyclic or overly deep bone hierarchy");
                ancestor = parents.get(ancestor);
                if (ancestor == null) throw invalid("unknown parent bone");
            }
        }
    }

    private Map<String, RawTexture> textures(Map<String, RawTexture> values, boolean required) throws IOException {
        // Encounter order affects the fallback texture and texture indices in the mapper.
        if (out != null) {
            if (required && values.isEmpty()) throw invalid("missing player texture");
            count(values.size(), MAX_TEXTURES, 14, "textures");
            Set<String> names = new HashSet<>();
            for (RawTexture raw : values.values()) {
                if (!names.add(raw.name)) throw invalid("duplicate texture name");
                texture(raw);
            }
            return values;
        }
        int count = count(0, MAX_TEXTURES, 14, "textures");
        if (required && count == 0) throw invalid("missing player texture");
        Map<String, RawTexture> result = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            RawTexture raw = texture(null);
            add(result, raw.name, raw, "texture name");
        }
        return result;
    }

    private RawTexture texture(RawTexture raw) throws IOException {
        if (++textureCount > 64) throw invalid("total texture count exceeded");
        if (in != null) raw = new RawTexture();
        String name = name(raw.name, false, "texture name");
        Pixels base = pixels(raw.width, raw.height, raw.imageFormat, raw.data);
        Set<Integer> types = new HashSet<>();
        List<RawTexture.SubTexture> materials = list(raw.subTextures, 2, 10, "material layers", sub -> {
            if (in != null) sub = new RawTexture.SubTexture();
            int type = choice(sub.specularType, 1, 2, "material layer type");
            if (!types.add(type)) throw invalid("duplicate material layer");
            Pixels material = pixels(sub.width, sub.height, sub.imageFormat, sub.data);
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

    private Pixels pixels(int width, int height, int format, byte[] data) throws IOException {
        width = dimension(width);
        height = dimension(height);
        long area = (long) width * height;
        pixels += area;
        if (pixels > MAX_PIXELS) throw rejected(Problem.TEXTURE, "total texture pixel limit exceeded");
        int bytes = (int) (area * 4);
        requireBytes(bytes + 1L);
        if (out != null) {
            if (data != null) localTextureBytes += data.length;
            if (localTextureBytes > 96L * 1024 * 1024) throw rejected(Problem.TEXTURE, "total local texture byte limit exceeded");
            out.writeByte(0); // v3 normalized RGBA encoding
            LookPackageTextures.writeRgba(out, width, height, format, data, bytes);
            return new Pixels(width, height, null);
        }
        choice(0, 0, 0, "texture encoding");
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

    private Map<String, RawAnimationFile> animationFiles(Map<String, RawAnimationFile> values, boolean player) throws IOException {
        int count = count(values.size(), player ? ANIMATION_FILES.size() : 16, 9, "animation files");
        if (out != null) {
            for (var entry : values.entrySet()) animationFile(entry.getKey(), entry.getValue(), player);
            return values;
        }
        Map<String, RawAnimationFile> result = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            var file = animationFile(null, new RawAnimationFile(), player);
            add(result, file.getKey(), file.getValue(), "animation file slot");
        }
        return result;
    }

    private Map.Entry<String, RawAnimationFile> animationFile(String key, RawAnimationFile raw, boolean player) throws IOException {
        key = name(key, false, "animation file slot");
        if (player && !ANIMATION_FILES.contains(key)) throw invalid("unsupported animation file slot");
        int size = count(raw.animations.size(), MAX_ANIMATIONS, 12, "animations");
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
        if (++animations > MAX_ANIMATIONS) throw invalid("total animation limit exceeded");
        if (in != null) raw = new RawAnimation();
        String name = name(raw.name, false, "animation name");
        // The folder importer uses an explicit indefinite length for animations with no duration.
        // Encode this separately so no IEEE special value enters the payload.
        float length = flag(raw.length == Float.POSITIVE_INFINITY) ? Float.POSITIVE_INFINITY : time(raw.length);
        int loopMode = choice(raw.loopMode, 0, 3, "animation loop mode");
        Object blend = flag(raw.blendWeight != null) ? animationValue(raw.blendWeight, MAX_COORDINATE) : null;
        List<RawBoneAnimation> channels = list(raw.boneAnimations, MAX_BONES, 14, "animation bones", !validating, this::boneAnimation);
        List<RawTimelineEvent> timeline = list(raw.timelineEvents, 1024, 8, "timeline events", this::timeline);
        List<RawSoundEffect> sounds = list(raw.soundEffects, 1024, 8, "animation sounds", this::soundEffect);
        if (in != null) {
            raw.name = name;
            raw.length = length;
            raw.loopMode = loopMode;
            raw.blendWeight = blend;
            raw.boneAnimations = channels;
            raw.timelineEvents = timeline;
            raw.soundEffects = sounds;
        }
        return raw;
    }

    private RawTimelineEvent timeline(RawTimelineEvent raw) throws IOException {
        event();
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
        event();
        return name(orEmpty(value), true, "sound effect name");
    }

    private void event() throws IOException {
        if (++events > MAX_EVENTS) throw invalid("total animation and controller event limit exceeded");
    }

    private List<String> eventSources(List<String> values) throws IOException {
        return list(values, 1024, 4, "event source items", this::expression);
    }

    private RawBoneAnimation boneAnimation(RawBoneAnimation raw) throws IOException {
        if (++boneAnimations > MAX_BONE_ANIMATIONS) throw invalid("total animated bone limit exceeded");
        String bone = animatedBoneName(raw == null ? null : raw.boneName);
        var rotation = channel(raw == null ? null : raw.rotation);
        var position = channel(raw == null ? null : raw.position);
        var scale = channel(raw == null ? null : raw.scale);
        if (materialize) {
            raw = new RawBoneAnimation();
            raw.boneName = bone;
            raw.rotation = rotation;
            raw.position = position;
            raw.scale = scale;
        }
        return raw;
    }

    // A short is either a literal UTF-8 byte count or a backward reference
    // to an earlier literal. Full tables continue to accept new literals.
    private String animatedBoneName(String name) throws IOException {
        if (in != null) {
            int token = in.readUnsignedShort();
            if ((token & BONE_NAME_REFERENCE) != 0) {
                int index = token ^ BONE_NAME_REFERENCE;
                if (index >= readBoneNames.size()) throw invalid("invalid animated bone name reference");
                return readBoneNames.get(index);
            }
            if (token > MAX_NAME_BYTES) throw invalid("invalid text length");
            requireBytes(token);
            name = checkName(textReader.read(in, token, true), false, "animated bone name");
            if (readBoneNames.size() < MAX_BONE_NAME_REFS) readBoneNames.add(name);
            return name;
        }
        Integer ref = writtenBoneNames.get(name);
        if (ref != null) {
            out.writeShort(BONE_NAME_REFERENCE | ref);
        } else {
            checkName(name, false, "animated bone name");
            writeText(name, MAX_NAME_BYTES, false, true);
            if (writtenBoneNames.size() < MAX_BONE_NAME_REFS) writtenBoneNames.put(name, writtenBoneNames.size());
        }
        return name;
    }

    private List<RawKeyframe> channel(List<RawKeyframe> values) throws IOException {
        int size = count(in == null ? values.size() : 0, 4096, 6, "keyframes");
        List<RawKeyframe> channel = materialize ? new ArrayList<>(size) : values;
        float previous = -1f;
        for (int i = 0; i < size; i++) {
            RawKeyframe frame = in == null ? values.get(i) : materialize ? new RawKeyframe() : null;
            float timestamp = time(frame == null ? 0 : frame.timestamp);
            if (timestamp < previous) throw invalid("unordered keyframes");
            previous = timestamp;
            keyframe(frame, timestamp);
            if (materialize) channel.add(frame);
        }
        return channel;
    }

    private void keyframe(RawKeyframe raw, float timestamp) throws IOException {
        if (++keyframes > MAX_KEYFRAMES) throw invalid("total keyframe limit exceeded");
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
        Object[] post = values(raw == null ? null : raw.postData);
        Object[] pre = hasPre ? values(raw == null ? null : raw.preData) : null;
        if (materialize) {
            raw.timestamp = timestamp;
            raw.interpolationMode = flags & 3;
            raw.hasPreData = hasPre;
            raw.postData = post;
            if (hasPre) raw.preData = pre;
        }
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
                            -MAX_CHANNEL_VALUE, MAX_CHANNEL_VALUE, "animation value");
                };
                if (materialize) data[i] = value;
            }
        }
        return data;
    }

    private Object animationValue(Object value, float limit) throws IOException {
        if (out != null && !(value instanceof Float || value instanceof String)) throw invalid("unsupported animation value");
        if (flag(value instanceof String)) return expression((String) value);
        float number = number(value instanceof Float n ? n : 0f, -limit, limit, "animation value");
        return validating ? null : number;
    }

    private List<RawAnimationControllerFile> controllers(List<RawAnimationControllerFile> values) throws IOException {
        return list(values, 32, 4, "controller files", this::controllerFile);
    }

    private RawAnimationControllerFile controllerFile(RawAnimationControllerFile raw) throws IOException {
        if (in != null) raw = new RawAnimationControllerFile();
        int count = count(raw.controllers.size(), MAX_CONTROLLERS, 13, "controllers");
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
        if (++controllers > MAX_CONTROLLERS) throw invalid("total controller limit exceeded");
        if (in != null) raw = new RawAnimationController();
        String controllerName = name(raw.animationName, false, "controller name");
        String initial = name(orEmpty(raw.initialState), true, "initial state");
        List<RawControllerState> list = list(raw.states, 256, 22, "controller states", this::state);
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
        if (++states > MAX_STATES) throw invalid("total controller state limit exceeded");
        if (in != null) raw = new RawControllerState();
        String name = name(raw.name, false, "controller state name");
        List<Map.Entry<String, String>> animations = list(raw.animations, 128, 8, "state animations", this::edge);
        List<Map.Entry<String, String>> transitions = list(raw.transitions, 128, 8, "state transitions", this::edge);
        List<String> onEntry = eventSources(raw.onEntry);
        List<String> onExit = eventSources(raw.onExit);
        List<String> sounds = list(raw.soundEffects, 128, 4, "controller sounds", this::soundName);
        float blend = time(raw.blendTransitionValue);
        boolean shortest = flag(raw.blendViaShortestPath);
        int size = count(raw.blendTransitions.size(), 256, 8, "state blend curve points");
        if (size == 1) throw invalid("a state blend curve requires at least two points");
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
            raw.blendViaShortestPath = shortest;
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

    private Map.Entry<String, String> edge(Map.Entry<String, String> entry) throws IOException {
        if (++edges > MAX_CONTROLLER_EDGES) throw invalid("total controller edge limit exceeded");
        String target = name(entry == null ? null : entry.getKey(), true, "controller target");
        return Map.entry(target, expression(entry == null ? null : entry.getValue()));
    }

    private String expression(String value) throws IOException {
        return text(value, LookPackageExpression.MAX_ITEM_BYTES, true);
    }

    private int dimension(int value) throws IOException {
        if (in != null) value = in.readUnsignedShort();
        if (value < 1 || value > MAX_DIMENSION) throw rejected(Problem.TEXTURE, "texture dimensions are out of bounds");
        if (out != null) out.writeShort(value);
        return value;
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
        if (in != null) {
            requireBytes(4L * size);
            values = new float[size];
        } else if (size != 0 && (values == null || values.length != size)) {
            throw invalid("invalid vector length");
        }
        for (int i = 0; i < size; i++) {
            float value = coordinate(values[i]);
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
        if (!Float.isFinite(value) || value < min || value > max) throw invalid(field + " is out of bounds");
    }

    private String name(String value, boolean allowEmpty, String field) throws IOException {
        return checkName(text(value, MAX_NAME_BYTES), allowEmpty, field);
    }

    private static String checkName(String value, boolean allowEmpty, String field) throws IOException {
        if (value == null || (!allowEmpty && value.isBlank()) || value.equals(".") || value.equals("..")) {
            throw invalid("invalid " + field);
        }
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
            if (source) sources.spend(length);
            return textReader.read(in, length, !(source && validating));
        }
        writeText(value, max, source, false);
        return value;
    }

    private void writeText(String value, int max, boolean source, boolean shortLength) throws IOException {
        if (value == null || value.length() > max) throw invalid("invalid text length");
        try {
            ByteBuffer bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
            int length = bytes.remaining();
            if (shortLength) {
                if (length > max) throw invalid("text bytes limit exceeded");
                out.writeShort(length);
                requireBytes(length);
            } else {
                count(length, max, 1, "text bytes");
            }
            if (source) sources.spend(length);
            out.write(bytes.array(), bytes.arrayOffset() + bytes.position(), length);
        } catch (CharacterCodingException e) {
            throw invalid("invalid UTF-8");
        }
    }

    /** Strict UTF-8 decoding with frame-local scratch storage. */
    private static final class TextReader {
        private final ByteBuffer bytes = ByteBuffer.allocate(LookPackageExpression.MAX_ITEM_BYTES);
        private final CharBuffer chars = CharBuffer.allocate(LookPackageExpression.MAX_ITEM_BYTES);
        private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();

        String read(DataInputStream in, int length, boolean retain) throws IOException {
            in.readFully(bytes.array(), 0, length);
            if (length == 0) return "";
            bytes.clear().limit(length);
            chars.clear();
            decoder.reset();
            if (!decoder.decode(bytes, chars, true).isUnderflow()) throw invalid("invalid UTF-8");
            return retain ? new String(chars.array(), 0, chars.position()) : "";
        }
    }

    private int count(int value, int max, int minimumElementBytes, String field) throws IOException {
        if (in != null) value = in.readInt();
        if (value < 0 || value > max) throw invalid(field + " limit exceeded");
        if (out != null) out.writeInt(value);
        requireBytes((long) value * minimumElementBytes);
        return value;
    }

    private void requireBytes(long bytes) throws IOException {
        if (bytes > remaining.getAsInt()) throw rejected(Problem.SIZE, "unpacked size limit exceeded");
    }

    private <T> List<T> list(List<T> values, int max, int minBytes, String label, Element<T> element) throws IOException {
        return list(values, max, minBytes, label, true, element);
    }

    private <T> List<T> list(List<T> values, int max, int minBytes, String label, boolean retain, Element<T> element) throws IOException {
        if (in == null) {
            count(values.size(), max, minBytes, label);
            for (T value : values) element.transfer(value);
            return values;
        }
        int count = count(0, max, minBytes, label);
        if (!retain) {
            for (int i = 0; i < count; i++) element.transfer(null);
            return List.of();
        }
        List<T> result = new ArrayList<>(count);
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
