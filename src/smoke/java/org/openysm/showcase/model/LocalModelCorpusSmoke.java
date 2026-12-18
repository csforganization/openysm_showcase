package org.openysm.showcase.model;

import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.model.ModelAssemblyFactory;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.YSMFolderDeserializer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Comparator;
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
                        local++;
                        stage = "pack";
                        var descriptor = LookPackage.pack(raw, frame, limit, LookProtocol.MAX_UNPACKED);
                        stage = "verify";
                        var verified = LookPackage.verifyBody(frame, limit, LookProtocol.MAX_UNPACKED);
                        if (!descriptor.equals(verified.descriptor()) || !verified.textures().equals(raw.mainEntity.textures.keySet())) {
                            throw new IllegalStateException();
                        }
                        if (details) {
                            String v17;
                            try {
                                var legacy = LookPackage.validate(frame, descriptor.packedBytes(), descriptor.unpackedBytes(),
                                        LookPackage.Profile.V17);
                                if (!legacy.equals(descriptor)) throw new IllegalStateException("v17 descriptor mismatch");
                                v17 = "accepted";
                            } catch (LookPackage.Rejected rejected) {
                                v17 = rejected.problem().name();
                            } catch (java.io.IOException e) {
                                if (e instanceof LookPackage.CodecUnavailable || !String.valueOf(e.getMessage()).startsWith("Look package: ")) throw e;
                                v17 = e.getMessage();
                            }
                            System.out.printf("Sample %d: packed=%d raw=%d animations=%d tracks=%d v17=%s%n", index,
                                    descriptor.packedBytes(), descriptor.unpackedBytes(), own.getAnimationBundle().getMainAnimations().size(),
                                    own.getExpressionCache().getSoundEffects().size(), v17);
                        }
                        stage = "observer";
                        try (var input = Files.newInputStream(frame)) {
                            var copy = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
                            copy.properties.sha256 = descriptor.sha256();
                            var other = ShowcaseModels.assemble(copy);
                            if (input.read() != -1 || !own.getExpressionCache().getSoundEffects().keySet()
                                    .equals(other.getExpressionCache().getSoundEffects().keySet())
                                    || !own.getAnimationBundle().getMainAnimations().keySet()
                                    .equals(other.getAnimationBundle().getMainAnimations().keySet())) throw new IllegalStateException();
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

    private static ModelCatalogScanner.ModelScan scan(Path source, Path cache, Path catalog, byte[] key) {
        var result = new ModelCatalogScanner.ModelScan(cache, key, new ConcurrentHashMap<>(), catalog, false, false);
        result.localYsmLimit = LOCAL_LIMIT;
        try (var pool = ModelCatalogScanner.createLoadPool()) {
            pool.submit(() -> ModelCatalogScanner.scanSource(source, result)).join();
        }
        return result;
    }
}
