package org.openysm.showcase.model;

import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.model.ModelAssemblyFactory;
import org.openysm.showcase.client.model.PlayerModelBundle;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.YSMFolderDeserializer;
import org.openysm.showcase.resource.pojo.RawYsmModel;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Opt-in offline check. No game connection, player keys or installed caches are used. */
public final class LocalModelCorpusSmoke {
    private static final int LOCAL_LIMIT = 64 << 20;

    public static void main(String[] args) throws Exception {
        Path source = Path.of(args[0]).toRealPath();
        int expected = Integer.parseInt(args[1]);
        boolean details = expected <= 10;
        if (expected <= 0 || !Files.isDirectory(source) || Path.of(System.getProperty("java.io.tmpdir")).toRealPath().startsWith(source)) {
            throw new IllegalArgumentException("Supply a source directory, positive expected count and separate temp directory");
        }
        try (var defaults = new YSMFolderDeserializer(Path.of(args[2]))) {
            ModelAssemblyFactory.buildAssembly(YSMClientMapper.buildParsedBundle(defaults.deserialize(), "default"), true);
        }
        Path scratch = Files.createTempDirectory("showcase-corpus-").toRealPath();
        try {
            byte[] key = new byte[56];
            new SecureRandom().nextBytes(key);
            Path catalog = scratch.resolve("catalog.json");
            var cold = scan(source, scratch, catalog, key);
            if (cold.complete()) ModelCatalogScanner.writeCatalog(catalog, cold.catalog());
            var warm = scan(source, scratch, catalog, key);
            int index = 0, local = 0, published = 0, maxPacked = 0, maxRaw = 0;
            int arms = 0, items = 0, holds = 0, uses = 0, swings = 0, tracks = 0, multiplexed = 0;
            int limit = LookProtocol.DEFAULT_LIMITS.packedLimit();
            Path frame = scratch.resolve("model.look");
            for (var entry : new TreeMap<>(warm.models).entrySet()) {
                index++;
                String stage = "catalog";
                try {
                    String id = entry.getKey();
                    String hash = entry.getValue().getLoadedModelData().getModelHash();
                    if (!ClientModelCatalog.isDirectoryKey(id) || "default".equals(id)
                            || !hash.equals(cold.models.get(id).getLoadedModelData().getModelHash())) throw new IllegalStateException();
                    long[] hashes = YsmCrypt.calculateModelHashes(hash, key);
                    Path file = scratch.resolve("%016x%016x".formatted(hashes[0], hashes[1]));
                    stage = "local";
                    if (Files.size(file) > LOCAL_LIMIT) throw new IllegalStateException();
                    var payload = YsmCrypt.readInPlace(Files.readAllBytes(file), key);
                    try (var decoder = new YSMBinaryDeserializer(payload.data(), payload.formatVersion())) {
                        var raw = decoder.deserializeKeepOpen();
                        var own = ModelAssemblyFactory.buildAssembly(YSMClientMapper.buildParsedBundle(raw, id), false);
                        if (!hash.equals(own.getModelData().getModelHash())) throw new IllegalStateException();
                        stage = "first-person";
                        var ownBundle = own.getAnimationBundle();
                        var ownItems = bindings(ownBundle);
                        var authoredArms = authoredArms(raw);
                        if (!authoredArms.isEmpty()) arms++;
                        if (!ownItems.isEmpty()) items++;
                        if (ownItems.stream().anyMatch(name -> name.startsWith("hold_"))) holds++;
                        if (ownItems.stream().anyMatch(name -> name.startsWith("use_"))) uses++;
                        if (ownItems.stream().anyMatch(name -> name.startsWith("swing"))) swings++;
                        local++;
                        stage = "pack";
                        var descriptor = LookPackage.pack(raw, frame, limit);
                        stage = "verify";
                        var verified = LookPackage.verifyBody(frame, limit, descriptor.unpackedBytes());
                        if (!descriptor.equals(verified.descriptor()) || !verified.textures().equals(raw.mainEntity.textures.keySet())) {
                            throw new IllegalStateException();
                        }
                        if (details) {
                            System.out.printf("Sample %d: packed=%d raw=%d animations=%d tracks=%d%n", index,
                                    descriptor.packedBytes(), descriptor.unpackedBytes(), own.getAnimationBundle().getMainAnimations().size(),
                                    own.getExpressionCache().getSoundEffects().size());
                        }
                        stage = "observer";
                        try (var input = Files.newInputStream(frame)) {
                            var copy = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
                            copy.properties.sha256 = descriptor.sha256();
                            var other = ShowcaseModels.assemble(copy);
                            var otherBundle = other.getAnimationBundle();
                            if (!authoredArms.equals(authoredArms(copy))
                                    || !ownBundle.getArmAnimations().keySet().equals(otherBundle.getArmAnimations().keySet())
                                    || !ownItems.equals(bindings(otherBundle))) {
                                throw new IllegalStateException("First-person animations or item bindings changed on publication");
                            }
                            var localSounds = own.getExpressionCache().getSoundEffects();
                            var publicSounds = other.getExpressionCache().getSoundEffects();
                            if (input.read() != -1 || !localSounds.keySet().equals(publicSounds.keySet())
                                    || !own.getAnimationBundle().getMainAnimations().keySet()
                                    .equals(other.getAnimationBundle().getMainAnimations().keySet())) throw new IllegalStateException();
                            stage = "audio";
                            for (var sound : localSounds.entrySet()) {
                                var before = sound.getValue();
                                var after = publicSounds.get(sound.getKey());
                                if (before.getCodec() != after.getCodec() || before.getSampleRate() != after.getSampleRate()
                                        || before.getDuration() != after.getDuration() || before.getData() == null
                                        || !before.getData().equals(after.getData())) throw new IllegalStateException("Audio changed");
                                tracks++;
                                if (raw.soundFiles.get(sound.getKey()).data.length > before.getData().remaining()) multiplexed++;
                            }
                        }
                        published++;
                        maxPacked = Math.max(maxPacked, descriptor.packedBytes());
                        maxRaw = Math.max(maxRaw, descriptor.unpackedBytes());
                    }
                } catch (Exception | LinkageError failure) {
                    String reason = failure instanceof LookPackage.Rejected r ? r.problem() + ":" + r.field() : failure.getClass().getSimpleName();
                    var trace = failure.getStackTrace();
                    System.out.printf("Failed sample %d at %s: %s (%s)%n", index, stage, reason,
                            trace.length == 0 ? "no stack" : trace[0]);
                }
                if (index % 100 == 0) System.out.println("Checked " + index);
            }
            System.out.printf("Authored first-person arm clips in %d models, item branches in %d (hold %d, use %d, swing %d)%n",
                    arms, items, holds, uses, swings);
            System.out.printf("Matching local and observer audio tracks %d, including %d separated from video%n", tracks, multiplexed);
            System.out.printf("Expected %d, cold %d, warm %d, local %d, public %d, max packed %d, max raw %d%n",
                    expected, cold.models.size(), index, local, published, maxPacked, maxRaw);
            if (!cold.complete() || !warm.complete() || cold.models.size() != expected || index != expected || published != expected) {
                throw new AssertionError("Incomplete model coverage");
            }
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static Set<String> authoredArms(RawYsmModel raw) {
        // Check the files before fallback clips from the built-in assembly can mask a missing arm action.
        var names = new HashSet<String>();
        for (var entry : raw.mainEntity.animationFiles.entrySet()) {
            if ("fp_arm".equals(entry.getKey()) || "fp.arm".equals(entry.getKey())) {
                names.addAll(entry.getValue().animations.keySet());
            }
        }
        return names;
    }

    private static Set<String> bindings(PlayerModelBundle bundle) {
        var parts = bundle.firstPersonParts();
        var result = new HashSet<String>();
        for (String name : bundle.getMainAnimations().keySet()) {
            if (parts.hasBinding(name)) result.add(name);
        }
        return result;
    }

    private static ModelCatalogScanner.ModelScan scan(Path source, Path cache, Path catalog, byte[] key) {
        var result = new ModelCatalogScanner.ModelScan(cache, key, new ConcurrentHashMap<>(), catalog, false, false);
        result.localYsmLimit = LOCAL_LIMIT;
        try (var pool = ModelCatalogScanner.createLoadPool(false)) {
            pool.submit(() -> ModelCatalogScanner.scanSource(source, result)).join();
        }
        return result;
    }
}
