import com.google.gson.JsonParser;
import org.openysm.showcase.internal.legacy.YesModelUtils;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMFolderDeserializer;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Read-only source/cache and public-package check. Output contains anonymous ordinals. */
public final class ShowcaseModelCorpus {
    private static final int MIB = 1024 * 1024;
    private static final int FILE_LIMIT = 64 * MIB;
    private static final int CORPUS_LIMIT = 256;
    // Read the packaged value at runtime. javac would inline the baseline's constant.
    private static final int PACKAGE_VERSION = packageVersion();
    private static Path scratch;
    private static PrintStream report;
    private static int ordinal;

    public static void main(String[] args) {
        report = System.out;
        var discard = new PrintStream(OutputStream.nullOutputStream());
        System.setOut(discard);
        System.setErr(discard);
        ImageIO.setUseCache(false);
        try {
            scratch = Files.createTempFile(Path.of(args[0]), "publish-", ".pack").toRealPath();
            try {
                if (!args[1].isEmpty()) scan(Path.of(args[1]), false);
                if (!args[2].isEmpty()) caches(Path.of(args[2]));
            } finally {
                Files.delete(scratch);
            }
        } catch (Exception | LinkageError failure) {
            report.println("ERROR\t" + failure.getClass().getSimpleName());
            System.exit(1);
        }
    }

    private static void scan(Path root, boolean zipped) throws IOException {
        if (zipped && YSMFolderDeserializer.isModelFolder(root)) {
            record("zip-folder", 0, () -> folder(root));
            return;
        }
        // Once a folder is a complete model its individual files are resources, not other models.
        try (var entries = Files.list(root)) {
            for (Path path : entries.sorted(Comparator.comparing(Path::toString)).toList()) {
                var options = LinkOption.NOFOLLOW_LINKS;
                if (Files.isDirectory(path, options)) {
                    if (YSMFolderDeserializer.isModelFolder(path)) record(zipped ? "zip-folder" : "folder", 0, () -> folder(path));
                    else scan(path, zipped);
                } else if (Files.isRegularFile(path, options)) {
                    String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (lower.endsWith(".ysm")) ysm(path, zipped ? "zip-ysm" : "ysm");
                    else if (!zipped && lower.endsWith(".zip")) archive(path);
                }
            }
        }
    }

    private static void archive(Path archive) throws IOException {
        int start = ordinal;
        try (var zip = FileSystems.newFileSystem(archive)) {
            scan(zip.getPath("/"), true);
        } catch (IOException failure) {
            row("zip", 0, 0, "input_" + failure.getClass().getSimpleName(), 0, 0);
            return;
        }
        if (ordinal == start) row("zip", 0, 0, "no_model", 0, 0);
    }

    private static RawYsmModel folder(Path path) throws IOException {
        try (var model = new YSMFolderDeserializer(path)) {
            return model.deserialize();
        }
    }

    private static void ysm(Path source, String kind) throws IOException {
        byte[] bytes;
        try {
            bytes = bounded(source);
        } catch (IOException failure) {
            row(kind, 0, 0, "input_" + failure.getClass().getSimpleName(), 0, 0);
            return;
        }
        int envelope = YesModelUtils.getYsmCryptoVersion(bytes);
        record(kind, envelope, () -> {
            if (envelope == 1 || envelope == 2) {
                try (var folder = new YSMFolderDeserializer(YesModelUtils.input(bytes))) {
                    return folder.deserialize();
                }
            }
            if (envelope != 3) throw new IOException("Unknown model envelope");
            try (var binary = new YSMBinaryDeserializer(YsmCrypt.decryptYsmFile(bytes))) {
                var model = binary.deserializeKeepOpen();
                binary.parseYSMFooter(model);
                return model;
            }
        });
    }

    private static void caches(Path root) throws IOException {
        Path keyFile = root.resolveSibling("keys").resolve("server_index");
        if (Files.notExists(keyFile, LinkOption.NOFOLLOW_LINKS)) keyFile = root.resolve("server_index");
        var index = JsonParser.parseString(Files.readString(keyFile)).getAsJsonObject();
        byte[] key = Base64.getDecoder().decode(index.get("server_key").getAsString());
        List<Path> files;
        try (var entries = Files.list(root.resolve("server"))) {
            files = entries.filter(path -> path.getFileName().toString().matches("[0-9a-f]{32}"))
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
        }
        for (Path file : files) {
            record("cache", 0, () -> {
                var payload = YsmCrypt.readInPlace(bounded(file), key);
                try (var binary = new YSMBinaryDeserializer(payload.data(), payload.formatVersion())) {
                    return binary.deserializeKeepOpen();
                }
            });
        }
    }

    private static byte[] bounded(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(FILE_LIMIT + 1);
            if (bytes.length > FILE_LIMIT) throw new IOException("Fixture input exceeds probe limit");
            return bytes;
        }
    }

    private static void record(String kind, int envelope, Source source) {
        RawYsmModel model;
        try {
            model = source.load();
        } catch (Exception | LinkageError failure) {
            row(kind, envelope, 0, "input_" + failure.getClass().getSimpleName(), 0, 0);
            return;
        }
        if (model.mainEntity.mainModel == null || model.mainEntity.textures.isEmpty()) {
            row(kind, envelope, model.formatVersion, "incomplete_model", 0, 0);
            return;
        }
        LookPackage.Descriptor packed;
        String status = "default";
        try {
            packed = LookPackage.pack(model, scratch, 8 * MIB, 32 * MIB);
        } catch (LookPackage.Rejected failure) {
            if (failure.problem() != LookPackage.Problem.SIZE) {
                reject(kind, envelope, model, failure);
                return;
            }
            status = "raised_limits";
            try {
                packed = LookPackage.pack(model, scratch, 32 * MIB, 64 * MIB);
            } catch (Exception | LinkageError limited) {
                reject(kind, envelope, model, limited);
                return;
            }
        } catch (Exception | LinkageError failure) {
            reject(kind, envelope, model, failure);
            return;
        }
        try (var input = Files.newInputStream(scratch)) {
            if (!packed.equals(LookPackage.validate(scratch, 32 * MIB, 64 * MIB))) {
                throw new IOException("Descriptor mismatch");
            }
            var observer = LookPackage.readExact(input, packed.packedBytes(), packed.unpackedBytes());
            ShowcasePackBenchmark.checkParity(model, observer);
            if (!scriptProjection(model).equals(scriptProjection(observer))) {
                throw new IOException("Animation source or slot changed");
            }
            if (PACKAGE_VERSION >= 5 && !authoredText(model).equals(authoredText(observer))) {
                throw new IOException("Form or language text changed");
            }
        } catch (Exception | LinkageError failure) {
            status = "roundtrip_" + failure.getClass().getSimpleName();
        }
        row(kind, envelope, model.formatVersion, status, packed.packedBytes(), packed.unpackedBytes());
    }

    private static int packageVersion() {
        try {
            return LookPackage.class.getField("VERSION").getInt(null);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static List<Object> scriptProjection(RawYsmModel model) {
        var projection = new ArrayList<>();
        scripts(projection, model.mainEntity.animationFiles, model.mainEntity.animationControllerFiles);
        for (RawSubEntity entity : model.vehicles) scripts(projection, entity.animationFiles, entity.animationControllerFiles);
        for (RawSubEntity entity : model.projectiles) scripts(projection, entity.animationFiles, entity.animationControllerFiles);
        return projection;
    }

    private static void scripts(List<Object> entries, Map<String, RawAnimationFile> files,
                                List<RawAnimationControllerFile> controllers) {
        entries.add(List.copyOf(files.keySet()));
        for (var file : files.values()) {
            entries.add(file.animations.size());
            for (var animation : file.animations.values()) {
                entries.add(animation.name);
                entries.add(animation.blendWeight);
                entries.add(animation.boneAnimations.size());
                for (var bone : animation.boneAnimations) {
                    entries.add(bone.boneName);
                    for (var channel : List.of(bone.rotation, bone.position, bone.scale)) {
                        entries.add(channel.size());
                        for (var frame : channel) {
                            entries.add(Arrays.asList(frame.postData));
                            if (frame.hasPreData) entries.add(Arrays.asList(frame.preData));
                        }
                    }
                }
                entries.add(animation.timelineEvents.size());
                for (var event : animation.timelineEvents) entries.add(event.events);
                for (var effect : animation.soundEffects) entries.add(Objects.requireNonNullElse(effect.effectName, ""));
            }
        }
        for (var file : controllers) {
            for (var controller : file.controllers.values()) {
                for (var state : controller.states) {
                    entries.add(state.animations);
                    entries.add(state.transitions);
                    entries.add(state.onEntry);
                    entries.add(state.onExit);
                    entries.add(state.soundEffects);
                }
            }
        }
    }

    private static List<Object> authoredText(RawYsmModel model) {
        var text = new ArrayList<>();
        var effective = new java.util.LinkedHashMap<String, ExtraAnimationButton>();
        for (var button : model.properties.extraAnimationButtons) effective.put(Objects.requireNonNullElse(button.id, ""), button);
        for (var entry : effective.entrySet()) {
            var button = entry.getValue();
            text.add(List.of(entry.getKey(), Objects.requireNonNullElse(button.name, ""),
                    Objects.requireNonNullElse(button.description, "")));
            for (var form : button.forms) {
                if (!List.of("checkbox", "radio", "range").contains(form.type)) continue;
                text.add(List.of(form.type, Objects.requireNonNullElse(form.title, ""),
                        Objects.requireNonNullElse(form.description, ""), Objects.requireNonNullElse(form.defaultValue, "")));
                if (form.type.equals("radio")) text.add(List.copyOf(form.labels.entrySet()));
            }
        }
        model.languageFiles.forEach((locale, file) -> text.add(List.of(locale, file.data)));
        return text;
    }

    private static void reject(String kind, int envelope, RawYsmModel model, Throwable failure) {
        // Map selected fixed diagnostics to stable names without emitting model text or paths.
        String message = failure.getMessage();
        boolean expression = failure.getStackTrace().length > 0 && java.util.Arrays.stream(failure.getStackTrace())
                .anyMatch(frame -> frame.getClassName().endsWith("LookPackagePayload") && frame.getMethodName().equals("expression"));
        boolean mapping = java.util.Arrays.stream(failure.getStackTrace())
                .anyMatch(frame -> frame.getClassName().endsWith("LookPackagePayload") && frame.getMethodName().equals("actionMappings"));
        String reason = switch (message == null ? "" : message) {
            case "Look package: total face limit exceeded" -> "face_count";
            case "Look package: event source items limit exceeded" -> "event_source_count";
            case "Look package: invalid action id" -> "action_id";
            case "Look package: invalid text length", "Look package: text bytes limit exceeded" ->
                    expression ? "expression_item" : mapping ? "action_text" : "text_item";
            case "Look package: unsupported animation file slot" -> "animation_slot";
            case "Look package: texture dimensions are out of bounds" -> "texture_dimension";
            case "Look package: total texture pixel limit exceeded" -> "texture_pixels";
            case "Look package: invalid bone name" -> "bone_name";
            case "Look package: unknown parent bone" -> "bone_parent";
            case "Look package: numeric value is out of bounds" -> "numeric_value";
            case "Look package: geometry texture width is out of bounds", "Look package: geometry texture height is out of bounds" -> "logical_atlas";
            case "Look package: layers limit exceeded" -> "materials";
            case "Look package: duplicate material layer" -> "duplicate_material";
            case "Look package: a state blend curve requires at least two points" -> "single_point_blend_curve";
            case "Look package: unordered blend curve points" -> "blend_curve_order";
            case "Look package: unordered keyframes" -> "keyframe_order";
            case "Look package: total keyframe limit exceeded" -> "keyframe_count";
            case "Look package: total animated bone limit exceeded" -> "animated_bone_count";
            case "Look package: total controller edge limit exceeded" -> "controller_edge_count";
            case "Look package: invalid keyframe interpolation" -> "keyframe_interpolation";
            case "Look package: animation value is out of bounds" -> "animation_value";
            case "Look package: animation time is out of bounds" -> "animation_time";
            case "Look package: invalid subentity registry identifier" -> "attachment_registry_id";
            case "Look package: invalid keyframe vector" -> "keyframe_vector";
            case "Look package: action mappings limit exceeded" -> "action_count";
            case "Look package: cyclic or overly deep bone hierarchy" -> "bone_depth";
            default -> failure instanceof LookPackage.Rejected limited ? limited.problem().name().toLowerCase(Locale.ROOT)
                    : failure.getClass().getSimpleName();
        };
        row(kind, envelope, model.formatVersion, "projection_" + reason, 0, 0);
    }

    private static void row(String kind, int envelope, int version, String result, int packed, int expanded) {
        if (++ordinal > CORPUS_LIMIT) throw new IllegalStateException("Corpus exceeds 256 models");
        report.printf("MODEL\t%d\t%s\t%d\t%d\t%s\t%d\t%d%n", ordinal, kind, envelope, version, result, packed, expanded);
    }

    @FunctionalInterface
    private interface Source {
        RawYsmModel load() throws Exception;
    }
}
