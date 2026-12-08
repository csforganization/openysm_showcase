import com.google.gson.JsonParser;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;
import rip.ysm.imagestream.avif.AvifDecoder;
import rip.ysm.imagestream.webp.WebpDecoder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Standalone JDK 25 source launcher fixture. Only numeric sample IDs leave this process. */
public class ShowcasePackBenchmark {
    private static final int MIB = 1024 * 1024;
    private static final int MAX_PACKED = 8 * MIB;
    private static final int MAX_RAW = 32 * MIB;
    private static final String[] STAGES = {"pack", "validate", "read_exact"};
    private static final java.lang.management.ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    private static String phase = "setup";
    private static int ordinal;

    private record Sample(RawYsmModel model, int inputPacked, int inputRaw) {}
    private record Inputs(List<Sample> samples, List<Integer> selected, int discovered, int unreadable, int rejected) {}

    public static void main(String[] args) {
        var protocol = System.out;
        // Keep dependency diagnostics and exception messages out of the protocol and tool logs.
        var discard = new PrintStream(OutputStream.nullOutputStream());
        System.setOut(discard);
        System.setErr(discard);
        try {
            run(args, protocol);
        } catch (Exception | LinkageError e) {
            protocol.printf("ERROR\t%s\t%d\t%s%n", phase, ordinal, e.getClass().getSimpleName());
            System.exit(1);
        }
    }

    private static void run(String[] args, PrintStream out) throws Exception {
        if (Runtime.version().feature() != 25 || !CPU.isCurrentThreadCpuTimeSupported()) {
            throw new IllegalStateException();
        }
        CPU.setThreadCpuTimeEnabled(true);
        ImageIO.setUseCache(false);
        int count = Integer.parseInt(args[2]);
        int warmups = Integer.parseInt(args[3]);
        int passes = Integer.parseInt(args[4]);
        boolean read = Boolean.parseBoolean(args[5]);
        phase = "scratch";
        Path temp = Files.createTempFile(Path.of(args[1]), "showcase-package-", ".pack");
        try {
            phase = "inputs";
            Set<Integer> selection = args.length < 7 || args[6].isEmpty() ? Set.of() :
                    new HashSet<>(Arrays.stream(args[6].split(",")).map(Integer::valueOf).toList());
            Inputs inputs = args[0].isEmpty() ? synthetic(count) : cache(Path.of(args[0]), count, selection, temp);
            List<Sample> samples = inputs.samples();
            out.printf("INPUT\t%d\t%d\t%d\t%d%n", inputs.discovered(), inputs.unreadable(), inputs.rejected(), samples.size());
            if (samples.size() != count) throw new IllegalStateException();
            out.println("SELECT\t" + String.join(",", inputs.selected().stream().map(Object::toString).toList()));
            if (Boolean.parseBoolean(args[7])) return;
            // Check publication projection before recording. No parity work in measured passes.
            for (int model = 0; model < count; model++) {
                Sample sample = samples.get(model);
                ordinal = model + 1;
                phase = "pack_check";
                var descriptor = LookPackage.pack(sample.model(), temp, MAX_PACKED, MAX_RAW);
                phase = "descriptor_check";
                if (!descriptor.equals(LookPackage.validate(temp, MAX_PACKED, MAX_RAW))) {
                    throw new IllegalStateException();
                }
                phase = "roundtrip_check";
                if (read) checkParity(sample.model(), readExact(temp, descriptor));
                Counts counts = new Counts(sample.model());
                out.printf("MODEL\t%d\t%d\t%d\t%d\t%d\t%s%n", ordinal, sample.inputPacked(),
                        sample.inputRaw(), descriptor.packedBytes(), descriptor.unpackedBytes(), counts.columns());
            }
            for (int pass = 0; pass < warmups + passes; pass++) {
                for (int index = 0; index < count; index++) {
                    int model = (index + pass) % count;
                    ordinal = model + 1;
                    sample(samples.get(model).model(), temp, pass - warmups, read, out);
                }
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void sample(RawYsmModel raw, Path file, int pass, boolean read, PrintStream out) throws IOException {
        long[] cpu = new long[3];
        long[] wall = new long[3];
        phase = STAGES[0];
        long startWall = System.nanoTime();
        long startCpu = CPU.getCurrentThreadCpuTime();
        var packed = LookPackage.pack(raw, file, MAX_PACKED, MAX_RAW);
        cpu[0] = CPU.getCurrentThreadCpuTime() - startCpu;
        wall[0] = System.nanoTime() - startWall;

        phase = STAGES[1];
        startWall = System.nanoTime();
        startCpu = CPU.getCurrentThreadCpuTime();
        var validated = LookPackage.validate(file, MAX_PACKED, MAX_RAW);
        cpu[1] = CPU.getCurrentThreadCpuTime() - startCpu;
        wall[1] = System.nanoTime() - startWall;
        if (!packed.equals(validated)) throw new IllegalStateException();

        if (read) {
            phase = STAGES[2];
            startWall = System.nanoTime();
            startCpu = CPU.getCurrentThreadCpuTime();
            readExact(file, packed);
            cpu[2] = CPU.getCurrentThreadCpuTime() - startCpu;
            wall[2] = System.nanoTime() - startWall;
        }
        if (pass < 0) return;
        for (int i = 0; i < (read ? 3 : 2); i++) {
            out.printf("TIMING\t%d\t%d\t%s\t%d\t%d\t%d\t%d%n", ordinal, pass + 1, STAGES[i],
                    cpu[i], wall[i], packed.packedBytes(), packed.unpackedBytes());
        }
    }

    private static RawYsmModel readExact(Path path, LookPackage.Descriptor descriptor) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            return LookPackage.readExact(in, descriptor.packedBytes(), descriptor.unpackedBytes());
        }
    }

    private static Inputs cache(Path cache, int limit, Set<Integer> selection, Path scratch) throws Exception {
        Path keyFile = cache.resolveSibling("keys").resolve("server_index");
        if (Files.notExists(keyFile, LinkOption.NOFOLLOW_LINKS)) keyFile = cache.resolve("server_index");
        var index = JsonParser.parseString(Files.readString(keyFile)).getAsJsonObject();
        byte[] key = Base64.getDecoder().decode(index.get("server_key").getAsString());
        List<Path> entries;
        try (var files = Files.list(cache.resolve("server"))) {
            // Stable private enumeration works with or without a saved catalog.
            entries = files.filter(path -> path.getFileName().toString().matches("[0-9a-f]{32}"))
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
        }
        var samples = new ArrayList<Sample>();
        var selected = new ArrayList<Integer>();
        int unreadable = 0;
        int rejected = 0;
        for (int indexInCorpus = 1; indexInCorpus <= entries.size() && samples.size() < limit; indexInCorpus++) {
            if (!selection.isEmpty() && !selection.contains(indexInCorpus)) continue;
            Sample sample;
            try (var input = Files.newInputStream(entries.get(indexInCorpus - 1), LinkOption.NOFOLLOW_LINKS)) {
                byte[] body = input.readNBytes(64 * MIB + 1);
                if (body.length > 64 * MIB) {
                    unreadable++;
                    continue;
                }
                var payload = YsmCrypt.readInPlace(body, key);
                try (var decoder = new YSMBinaryDeserializer(payload.data(), payload.formatVersion())) {
                    sample = new Sample(decoder.deserializeKeepOpen(), body.length, payload.data().length);
                }
            } catch (Exception e) {
                // Cache entries encrypted under an older key can coexist with current entries.
                unreadable++;
                continue;
            }
            if (selection.isEmpty()) {
                try {
                    LookPackage.pack(sample.model(), scratch, MAX_PACKED, MAX_RAW);
                } catch (IOException e) {
                    // Select on release acceptance once. A candidate must run on those exact inputs.
                    rejected++;
                    continue;
                }
            }
            samples.add(sample);
            selected.add(indexInCorpus);
        }
        return new Inputs(samples, selected, entries.size(), unreadable, rejected);
    }

    private static Inputs synthetic(int count) {
        var samples = new ArrayList<Sample>();
        for (int model = 0; model < count; model++) {
            int side = new int[]{128, 256, 512, 768, 1024}[model % 5];
            var rng = new SplittableRandom(0x2856e12L + model);
            var raw = new RawYsmModel();
            raw.properties.widthScale = 0.75f + (model % 3) / 16f;
            raw.properties.heightScale = 0.875f;
            raw.properties.allCutout = model % 2 == 0;
            raw.properties.renderLayersFirst = model % 3 == 0;
            raw.properties.mergeMultilineExpr = true;
            raw.properties.extraAnimations.put("fixture", "animation.fixture.0");
            raw.mainEntity.mainModel = geometry(8 + model * 3, side);
            raw.mainEntity.armModel = geometry(4, side);
            raw.mainEntity.textures.put("default", texture(side, model, rng));
            var animations = new RawAnimationFile();
            for (int i = 0; i < 2 + model % 8; i++) {
                var animation = new RawAnimation();
                animation.name = "animation.fixture." + i;
                animation.length = 2;
                var bone = new RawBoneAnimation();
                bone.boneName = "bone0";
                for (int frame = 0; frame < 8 + model % 16; frame++) {
                    var key = new RawKeyframe();
                    key.timestamp = (float) frame / 16;
                    key.postData = new Object[]{(float) frame, "query.anim_time", 0f};
                    bone.rotation.add(key);
                }
                animation.boneAnimations.add(bone);
                animations.animations.put(animation.name, animation);
            }
            raw.mainEntity.animationFiles.put("main", animations);
            raw.functionFiles.put("fixture", new RawDataFile("", "variable.fixture = 1;\n".getBytes(StandardCharsets.UTF_8)));
            // The generated DTO has no input archive or serialized source payload.
            samples.add(new Sample(raw, -1, -1));
        }
        return new Inputs(samples, List.of(), count, 0, 0);
    }

    private static RawGeometry geometry(int bones, int side) {
        var geometry = new RawGeometry();
        geometry.identifier = "geometry.fixture";
        geometry.textureWidth = geometry.textureHeight = side;
        for (int i = 0; i < bones; i++) {
            var bone = new RawBone();
            bone.name = "bone" + i;
            bone.parentName = i == 0 ? "" : "bone" + ((i - 1) / 2);
            bone.pivot = new float[]{i / 8f, i % 4, -0.125f};
            for (int j = 0; j < 3; j++) {
                var cube = new RawCube();
                for (int n = 0; n < 6; n++) {
                    var face = new RawFace();
                    face.normal[n % 3] = n < 3 ? 1 : -1;
                    for (int v = 0; v < 4; v++) {
                        face.positions[v] = new float[]{i + v / 4f, n + j / 8f, v % 2};
                        face.u[v] = (i + n + v) / 256f;
                        face.v[v] = (j + v) / 256f;
                    }
                    cube.faces.add(face);
                }
                bone.cubes.add(cube);
            }
            geometry.bones.add(bone);
        }
        return geometry;
    }

    private static RawTexture texture(int side, int model, SplittableRandom rng) {
        var texture = new RawTexture();
        texture.name = "default";
        texture.width = texture.height = side;
        texture.imageFormat = -1;
        texture.data = new byte[side * side * 4];
        for (int y = 0, offset = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                int color = 19 * (x / 8) + 7 * (y / 8) + ((x + y) / 64);
                int noise = model % 3 == 0 ? 0 : rng.nextInt(model % 3 == 1 ? 8 : 64);
                texture.data[offset++] = (byte) (color + noise);
                texture.data[offset++] = (byte) (color / 3 + noise);
                texture.data[offset++] = (byte) (color * 5 + noise);
                texture.data[offset++] = (byte) (x / 16 == y / 16 ? 127 : 255);
            }
        }
        return texture;
    }

    private static void check(boolean match) {
        if (!match) throw new IllegalStateException();
    }

    static void checkParity(RawYsmModel before, RawYsmModel after) throws Exception {
        check(new Counts(before).columns().equals(new Counts(after).columns()));
        RawProperties a = before.properties;
        RawProperties b = after.properties;
        check(Float.compare(a.widthScale, b.widthScale) == 0 && Float.compare(a.heightScale, b.heightScale) == 0
                && a.renderLayersFirst == b.renderLayersFirst && a.allCutout == b.allCutout
                && a.mergeMultilineExpr == b.mergeMultilineExpr
                && Objects.equals(Objects.requireNonNullElse(a.defaultTexture, ""), b.defaultTexture)
                && a.extraAnimations.equals(b.extraAnimations));
        check(a.extraAnimationClassifies.size() == b.extraAnimationClassifies.size());
        for (int i = 0; i < a.extraAnimationClassifies.size(); i++) {
            var left = a.extraAnimationClassifies.get(i);
            var right = b.extraAnimationClassifies.get(i);
            check(Objects.equals(left.id, right.id) && left.extras.equals(right.extras));
        }
        checkTextures(before.mainEntity.textures, after.mainEntity.textures);
        for (int i = 0; i < before.vehicles.size(); i++) {
            checkTextures(before.vehicles.get(i).textures, after.vehicles.get(i).textures);
        }
        for (int i = 0; i < before.projectiles.size(); i++) {
            checkTextures(before.projectiles.get(i).textures, after.projectiles.get(i).textures);
        }
        checkAssets(before.functionFiles, after.functionFiles);
        checkAssets(before.soundFiles, after.soundFiles);
    }

    private static void checkAssets(Map<String, RawDataFile> before, Map<String, RawDataFile> after) {
        check(before.keySet().equals(after.keySet()));
        before.forEach((key, value) -> check(Arrays.equals(value.data, after.get(key).data)));
    }

    private static void checkTextures(Map<String, RawTexture> before, Map<String, RawTexture> after) throws Exception {
        check(before.size() == after.size());
        var decoded = after.values().iterator();
        for (RawTexture original : before.values()) {
            RawTexture result = decoded.next();
            check(Objects.equals(original.name, result.name) && original.width == result.width
                    && original.height == result.height && original.subTextures.size() == result.subTextures.size());
            checkPixels(original.data, original.imageFormat, result.data, result.imageFormat, result.width, result.height);
            for (int i = 0; i < original.subTextures.size(); i++) {
                var a = original.subTextures.get(i);
                var b = result.subTextures.get(i);
                check(a.specularType == b.specularType && a.width == b.width && a.height == b.height);
                checkPixels(a.data, a.imageFormat, b.data, b.imageFormat, b.width, b.height);
            }
        }
    }

    private static void checkPixels(byte[] source, int format, byte[] actual, int outputFormat, int width, int height)
            throws Exception {
        check(outputFormat == -1 && actual.length == (long) width * height * 4);
        if (format == -1) {
            check(Arrays.equals(source, actual));
            return;
        }
        boolean webp = format == 4 || format == 0 && hasTag(source, 8, "WEBP");
        boolean avif = format == 5 || format == 0 && hasTag(source, 4, "ftyp");
        BufferedImage image = webp ? new WebpDecoder().read(source) : avif ? new AvifDecoder().read(source)
                : ImageIO.read(new ByteArrayInputStream(source));
        check(image != null && image.getWidth() == width && image.getHeight() == height);
        int[] row = new int[width];
        for (int y = 0, i = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int argb : row) {
                check(actual[i++] == (byte) (argb >>> 16) && actual[i++] == (byte) (argb >>> 8)
                        && actual[i++] == (byte) argb && actual[i++] == (byte) (argb >>> 24));
            }
        }
    }

    private static boolean hasTag(byte[] source, int offset, String tag) {
        if (source.length < offset + tag.length()) return false;
        for (int i = 0; i < tag.length(); i++) {
            if (source[offset + i] != tag.charAt(i)) return false;
        }
        return true;
    }

    private static final class Counts {
        int geometries, bones, cubes, faces, textures, layers, animations, keyframes, controllers, states;
        int vehicles, projectiles, functions, sounds, actionMappings, formButtons;
        long pixels;

        Counts(RawYsmModel model) {
            var main = model.mainEntity;
            geometry(main.armModel);
            var sub = new ArrayList<RawSubEntity>(model.vehicles);
            sub.addAll(model.projectiles);
            entity(main.mainModel, main.textures, main.animationFiles, main.animationControllerFiles);
            for (var entry : sub) entity(entry.model, entry.textures, entry.animationFiles, entry.animationControllerFiles);
            vehicles = model.vehicles.size();
            projectiles = model.projectiles.size();
            functions = model.functionFiles.size();
            sounds = model.soundFiles.size();
            actionMappings = model.properties.extraAnimations.size();
            for (var entry : model.properties.extraAnimationClassifies) actionMappings += entry.extras.size();
            formButtons = (int) model.properties.extraAnimationButtons.stream()
                    .map(button -> Objects.requireNonNullElse(button.id, "")).distinct().count();
        }

        private void geometry(RawGeometry geometry) {
            if (geometry == null) return;
            geometries++;
            bones += geometry.bones.size();
            for (var bone : geometry.bones) {
                cubes += bone.cubes.size();
                for (var cube : bone.cubes) faces += cube.faces.size();
            }
        }

        private void entity(RawGeometry geometry, Map<String, RawTexture> textures,
                            Map<String, RawAnimationFile> animations, List<RawAnimationControllerFile> controllers) {
            geometry(geometry);
            this.textures += textures.size();
            for (var texture : textures.values()) {
                pixels += (long) texture.width * texture.height;
                layers += texture.subTextures.size();
                for (var layer : texture.subTextures) pixels += (long) layer.width * layer.height;
            }
            for (var file : animations.values()) {
                this.animations += file.animations.size();
                for (var animation : file.animations.values()) {
                    for (var bone : animation.boneAnimations) {
                        keyframes += bone.rotation.size() + bone.position.size() + bone.scale.size();
                    }
                }
            }
            for (var file : controllers) {
                this.controllers += file.controllers.size();
                for (var controller : file.controllers.values()) states += controller.states.size();
            }
        }

        String columns() {
            return String.join("\t", Arrays.stream(new long[]{geometries, bones, cubes, faces, textures, layers, pixels,
                    animations, keyframes, controllers, states, vehicles, projectiles, functions, sounds,
                    actionMappings, formButtons}).mapToObj(Long::toString).toList());
        }
    }
}
