package org.openysm.showcase.model;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.format.ServerAnimationInfo;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.model.format.ServerModelInfo;
import org.openysm.showcase.model.format.ServerPackInfo;
import org.openysm.showcase.resource.ModelInfoMapper;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMBinarySerializer;
import org.openysm.showcase.resource.YSMFolderDeserializer;
import org.openysm.showcase.resource.mxc.MxcModelImporter;
import org.openysm.showcase.resource.models.MainModelInfo;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.openysm.showcase.fabric.ShowcaseFabricIds;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.legacy.YesModelUtils;
import org.openysm.showcase.internal.security.YSMByteBuf;
import org.openysm.showcase.internal.security.YsmCrypt;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipException;


/** Scans authored model sources and maintains the derived catalog for either runtime. */
public final class ModelCatalogScanner {
    private ModelCatalogScanner() {}

    private static final Gson GSON = new Gson();
    private static final int CATALOG_VERSION = 4;
    private static final byte[] BINARY_IMPORT_REVISION = "OpenYSM Showcase binary import 1\0".getBytes(StandardCharsets.US_ASCII);
    private static final Object MXC_IMPORT_LOCK = new Object();

    static final class ModelScan {
        final Path cacheDir;
        final byte[] key;
        final Map<String, ServerPackInfo> packs;
        final boolean recheckContent;
        final boolean followLinks;
        final AtomicInteger failures = new AtomicInteger();
        volatile boolean incompleteTraversal;
        final Map<String, ServerModelData> models = new ConcurrentHashMap<>();
        final Set<String> authIds = ConcurrentHashMap.newKeySet();
        final Set<String> validCacheFiles = ConcurrentHashMap.newKeySet();
        final ConcurrentMap<String, SourceSnapshot> snapshots = new ConcurrentHashMap<>();
        final CatalogFile previous;
        final Map<String, CachedModelMetadata> next = new ConcurrentHashMap<>();

        boolean complete() {
            return !incompleteTraversal && failures.get() == 0;
        }

        ModelScan(Path cacheDir, byte[] key, Map<String, ServerPackInfo> packs, Path catalog,
                  boolean recheckContent, boolean followLinks) {
            this.cacheDir = cacheDir;
            this.key = key;
            this.packs = packs;
            this.recheckContent = recheckContent;
            this.followLinks = followLinks;
            this.previous = readCatalog(catalog);
        }

        CatalogFile catalog() {
            var catalog = new CatalogFile();
            catalog.models.putAll(next);
            return catalog;
        }
    }

    static class CatalogFile {
        int version = CATALOG_VERSION;
        Map<String, CachedModelMetadata> models = new LinkedHashMap<>();
    }

    static class CachedModelMetadata {
        SourceSnapshot source;
        boolean auth;
        boolean customSkinModel;
        RawYsmModel.RawMetadata metadata;
        RawYsmModel.RawProperties properties;
        RawYsmModel.RawFooter footer;
        int bones;
        int cubes;
        int faces;
        Map<String, String[]> animations;
        Map<String, Map<String, String>> translations;
        String[] textures;
        String[][] projectiles;
        String[][] vehicles;
        long cacheSize;
        long cacheModified;
    }

    private static class SourceSnapshot {
        String fingerprint;
        Map<String, SourceFileState> files = new LinkedHashMap<>();
    }

    private static class SourceFileState {
        long size;
        long modified;
        String sha256;
    }

    private static @Nullable Path bundledAssets() {
        return ShowcaseFabricIds.container(ShowcaseFabricIds.CORE)
                .findPath("assets/" + OpenYsmShowcase.MOD_ID + "/builtin").orElse(null);
    }

    private static boolean matchesBundledTree(Path authored, Path shipped) {
        if (!Files.isDirectory(authored, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(shipped)) return false;
        try (var authoredPaths = Files.walk(authored); var shippedPaths = Files.walk(shipped)) {
            var files = authoredPaths.toList();
            if (files.size() != shippedPaths.count()) return false;
            for (Path file : files) {
                Path original = shipped.resolve(authored.relativize(file).toString().replace(File.separatorChar, '/'));
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isDirectory(original)) return false;
                } else if (!sameRegularFile(file, original)) return false;
            }
            return true;
        } catch (IOException | UncheckedIOException failure) {
            return false;
        }
    }

    private static boolean sameRegularFile(Path authored, Path shipped) throws IOException {
        return Files.isRegularFile(authored, LinkOption.NOFOLLOW_LINKS) && Files.isRegularFile(shipped)
                && Files.mismatch(authored, shipped) == -1;
    }

    public record LocalModelScan(Map<String, ServerModelData> models, Map<String, ServerPackInfo> packs, int failures) {}

    /** Scan the local domain without touching the server catalog, cache, or connections. */
    public static LocalModelScan scanLocalModels(byte[] key, boolean recheckContent) throws IOException {
        Path catalogFile = ModelStoragePaths.LOCAL_PICKER.resolve("catalog.json");
        var scan = new ModelScan(ModelStoragePaths.LOCAL_PICKER, key, new ConcurrentHashMap<>(), catalogFile, recheckContent, true);
        try (var pool = createLoadPool()) {
            pool.submit(() -> {
                scanBundledModels(scan, true, id -> false);
                scanSource(ModelStoragePaths.CLIENT_BUILT, scan, false);
                scanSource(ModelStoragePaths.CLIENT_CUSTOM, scan, false);
                scanSource(ModelStoragePaths.CLIENT_AUTHORIZED, scan, true);
            }).join();
        }
        if (scan.incompleteTraversal) throw new IOException("Could not enumerate the local model directories");
        if (scan.complete()) writeCatalog(catalogFile, scan.catalog());
        return new LocalModelScan(Map.copyOf(scan.models), Map.copyOf(scan.packs), scan.failures.get());
    }

    static ForkJoinPool createLoadPool() {
        int cpuLimit = Runtime.getRuntime().availableProcessors();
        Runtime runtime = Runtime.getRuntime();
        long usedMemory = runtime.totalMemory() - runtime.freeMemory();
        long availableMemory = runtime.maxMemory() - usedMemory;
        long perThreadBudget = 1024L * 1024 * 1024;
        int memoryLimit = Math.max(1, (int) Math.min(cpuLimit, availableMemory / perThreadBudget));
        int parallelism = Math.max(1, Math.min(cpuLimit, memoryLimit));
        OpenYsmShowcase.LOGGER.info("Begin build cache with {} worker(s). (cpu={}, mem={}MB free, budget={}MB/thread)", parallelism, cpuLimit, availableMemory / (1024 * 1024), perThreadBudget / (1024 * 1024));
        AtomicInteger index = new AtomicInteger();
        return new ForkJoinPool(parallelism, p -> {
            ForkJoinWorkerThread thread = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p);
            thread.setName("ModelWorker#" + index.getAndIncrement());
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY);
            return thread;
        }, null, true);
    }

    static void scanBundledModels(ModelScan scan, boolean local, java.util.function.Predicate<String> hidden) {
        Path assets = bundledAssets();
        if (assets == null) return;
        for (String path : BundledModels.PATHS) {
            String id = BundledModels.key(path);
            if (!local && hidden.test(id)) continue;
            Path folder = assets.resolve(path);
            processModelFolder(folder, id, folder, scan, false, "bundled");
        }
        if (local) scanDirectoryPacks(assets, "", scan);
    }

    static void scanSource(Path baseDir, ModelScan scan, boolean isAuth) {
        if (!Files.isDirectory(baseDir)) {
            scan.incompleteTraversal |= !Files.notExists(baseDir);
            return;
        }

        scanDirectoryPacks(baseDir, "", scan);
        String sourceGroup = baseDir.getFileName().toString();
        scanDirectoryModels(baseDir, "", scan, isAuth, sourceGroup, null);

        List<Path> zipFiles = new ArrayList<>();
        List<Path> sevenZipFiles = new ArrayList<>();
        List<FileVisitOption> options = scan.followLinks
                ? List.of(FileVisitOption.FOLLOW_LINKS) : List.of();
        try (Stream<Path> stream = options.isEmpty() ? Files.walk(baseDir)
                : Files.walk(baseDir, FileVisitOption.FOLLOW_LINKS)) {
            stream.filter(Files::isRegularFile).forEach(file -> {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.endsWith(".zip")) {
                    zipFiles.add(file);
                } else if (name.endsWith(".7z")) {
                    sevenZipFiles.add(file);
                }
            });
        } catch (FileSystemLoopException e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.warn("Symlink loop while scanning archives in: " + baseDir, e);
        } catch (IOException | UncheckedIOException e) {
            if (e instanceof UncheckedIOException unchecked && unchecked.getCause() instanceof FileSystemLoopException) {
                scan.failures.incrementAndGet();
            } else {
                scan.incompleteTraversal = true;
            }
            OpenYsmShowcase.LOGGER.error("Failed to collect model archives from: " + baseDir, e);
            return;
        }

        zipFiles.parallelStream().forEach(zipFile -> processZip(zipFile, baseDir, scan, isAuth, sourceGroup));
        sevenZipFiles.sort(Comparator.naturalOrder());
        for (Path archiveFile : sevenZipFiles) {
            try (SevenZipModelSource archive = SevenZipModelSource.open(archiveFile)) {
                scanArchiveRoot(archive.root(), archiveFile, baseDir, scan, isAuth, sourceGroup);
            } catch (Exception e) {
                scan.failures.incrementAndGet();
                OpenYsmShowcase.LOGGER.error("Failed to scan 7z model source: " + archiveFile, e);
            }
        }
    }

    private static FileSystem openModelZip(Path zipFile) throws IOException {
        try {
            return FileSystems.newFileSystem(zipFile);
        } catch (ZipException utf8) {
            // Older authoring tools can write unflagged GB18030 entry names.
            String message = utf8.getMessage();
            if (!"invalid CEN header (bad entry name)".equals(message)
                    && !"invalid CEN header (bad entry name or comment)".equals(message)) throw utf8;
            try {
                return FileSystems.newFileSystem(zipFile, Map.of("encoding", "GB18030"));
            } catch (IOException legacy) {
                legacy.addSuppressed(utf8);
                throw legacy;
            }
        }
    }

    private static void processZip(Path zipFile, Path baseDir, ModelScan scan, boolean isAuth, String sourceGroup) {
        try (FileSystem fs = openModelZip(zipFile)) {
            scanArchiveRoot(fs.getPath("/"), zipFile, baseDir, scan, isAuth, sourceGroup);
        } catch (Exception e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Failed to scan zip model source: " + zipFile, e);
        }
    }

    private static void scanArchiveRoot(Path root, Path archiveFile, Path baseDir, ModelScan scan, boolean isAuth, String sourceGroup) {
        String prefix = baseDir.relativize(archiveFile.getParent()).toString().replace('\\', '/');
        if (!prefix.isEmpty() && !prefix.endsWith("/")) prefix += '/';
        if (YSMFolderDeserializer.isModelFolder(root)) {
            String archiveName = archiveFile.getFileName().toString();
            String modelId = prefix + archiveName.substring(0, archiveName.lastIndexOf('.'));
            processModelFolder(root, modelId, archiveFile, scan, isAuth, sourceGroup);
        } else {
            scanDirectoryPacks(root, prefix, scan);
            scanDirectoryModels(root, prefix, scan, isAuth, sourceGroup, archiveFile);
        }
    }

    private static void scanDirectoryModels(Path searchRoot, String prefix, ModelScan scan, boolean isAuth, String sourceGroup, @Nullable Path sourceOverride) {
        if (searchRoot == null || !Files.isDirectory(searchRoot)) return;

        List<Path> modelFolders = new ArrayList<>();
        List<Path> binaryFiles = new ArrayList<>();

        try {
            Set<FileVisitOption> options = scan.followLinks
                    ? EnumSet.of(FileVisitOption.FOLLOW_LINKS) : EnumSet.noneOf(FileVisitOption.class);
            Files.walkFileTree(searchRoot, options, Integer.MAX_VALUE, new SimpleFileVisitor<>() {
                @Override
                public @NotNull FileVisitResult preVisitDirectory(@NotNull Path dir, @NotNull BasicFileAttributes attrs) {
                    if (dir.equals(searchRoot)) return FileVisitResult.CONTINUE;
                    try {
                        if (YSMFolderDeserializer.isModelFolder(dir)) {
                            modelFolders.add(dir);
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                    } catch (Exception e) {
                        scan.failures.incrementAndGet();
                        OpenYsmShowcase.LOGGER.error("Error checking directory: " + dir, e);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public @NotNull FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attrs) {
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (attrs.isRegularFile() && (name.endsWith(".ysm") || name.endsWith(".mxc"))) {
                        binaryFiles.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public @NotNull FileVisitResult visitFileFailed(@NotNull Path file, @NotNull IOException exc) {
                    if (exc instanceof FileSystemLoopException) {
                        OpenYsmShowcase.LOGGER.warn("Symlink loop skipped at: " + file);
                        return FileVisitResult.CONTINUE;
                    }
                    if (sourceOverride == null) scan.incompleteTraversal = true;
                    else scan.failures.incrementAndGet();
                    OpenYsmShowcase.LOGGER.warn("Failed to visit: " + file, exc);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            if (sourceOverride == null) scan.incompleteTraversal = true;
            else scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Failed to walk directory tree: " + searchRoot, e);
            return;
        }

        modelFolders.parallelStream().forEach(dir -> {
            String modelId = prefix + searchRoot.relativize(dir).toString().replace('\\', '/');
            Path source = sourceOverride != null ? sourceOverride : dir;
            processModelFolder(dir, modelId, source, scan, isAuth, sourceGroup);
        });
        binaryFiles.parallelStream().forEach(file -> processBinaryModel(file, searchRoot, prefix, scan, isAuth, sourceGroup, sourceOverride));
    }

    private static boolean keepExistingArchiveEntry(Path archive, String modelId, String key,
                                                    Map<String, CachedModelMetadata> catalog) {
        if (archive == null || !archive.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".7z")
                || !catalog.containsKey(key)) return false;
        // New 7z support must not replace an existing model selection in the same source group.
        OpenYsmShowcase.LOGGER.warn("Ignoring duplicate 7z model id {} in {}", modelId, archive);
        return true;
    }

    private static void processModelFolder(Path dir, String modelId, Path source, ModelScan scan, boolean isAuth, String sourceGroup) {
        try {
            if (!sourceGroup.equals("bundled") && BundledModels.reserved(modelId)) return;
            if (sourceGroup.equals("built") && dir.equals(source) && BundledModels.PATHS.contains(modelId)) {
                Path assets = bundledAssets();
                if (assets != null && matchesBundledTree(dir, assets.resolve(modelId))) return;
            }
            String key = catalogKey(sourceGroup, modelId);
            if (!dir.equals(source) && keepExistingArchiveEntry(source, modelId, key, scan.next)) return;
            CachedModelMetadata previous = scan.previous.models.get(key);
            SourceSnapshot current = snapshot(source, previous == null || scan.recheckContent ? null : previous.source, scan.snapshots);
            ServerModelData cached = restoreCachedModel(modelId, previous, current, scan, isAuth);
            if (cached != null) {
                registerModel(key, modelId, cached, previous, current, scan, isAuth);
                return;
            }

            RawYsmModel rawModel = null;
            try (YSMFolderDeserializer deserializer = new YSMFolderDeserializer(dir)) {
                rawModel = deserializer.deserialize();
            } catch (Exception e) {
                scan.failures.incrementAndGet();
                OpenYsmShowcase.LOGGER.error("Failed to load model at: " + dir, e);
            }

            if (rawModel != null) {
                try {
                    registerParsedModel(key, modelId, rawModel, current, scan, isAuth);
                } catch (Exception e) {
                    scan.failures.incrementAndGet();
                    OpenYsmShowcase.LOGGER.error("Failed to process model at: " + dir, e);
                }
            }
        } catch (Exception e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Error processing model folder: " + dir, e);
        }
    }

    private static void processBinaryModel(Path file, Path searchRoot, String prefix, ModelScan scan, boolean isAuth, String sourceGroup, @Nullable Path sourceOverride) {
        try {
            String modelId = prefix + searchRoot.relativize(file).toString().replace('\\', '/');
            if (BundledModels.reserved(modelId)) return;
            String key = catalogKey(sourceGroup, modelId);
            CachedModelMetadata previous = scan.previous.models.get(key);
            if (keepExistingArchiveEntry(sourceOverride, modelId, key, scan.next)) return;
            Path source = sourceOverride != null ? sourceOverride : file;
            boolean mxc = isMxcFile(file);
            SourceSnapshot prior = previous == null || scan.recheckContent ? null : previous.source;
            SourceSnapshot current = mxc ? snapshot(source, null, scan.snapshots, MxcModelImporter.IMPORT_REVISION)
                    : snapshot(source, prior, scan.snapshots);
            ServerModelData cached = restoreCachedModel(modelId, previous, current, scan, isAuth);
            if (cached != null) {
                registerModel(key, modelId, cached, previous, current, scan, isAuth);
                return;
            }
            if (mxc) {
                synchronized (MXC_IMPORT_LOCK) {
                    var model = MxcModelImporter.read(file);
                    registerParsedModel(key, modelId, model, current, scan, isAuth);
                }
            } else {
                registerParsedModel(key, modelId, readYsmModel(file), current, scan, isAuth);
            }
        } catch (Exception e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Failed to load binary model at: " + file, e);
        }
    }

    private static boolean isMxcFile(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mxc");
    }

    private static RawYsmModel readYsmModel(Path file) throws Exception {
        byte[] raw = Files.readAllBytes(file);
        int ysmCryptoVersion = YesModelUtils.getYsmCryptoVersion(raw);
        if (ysmCryptoVersion == -1) throw new IllegalStateException("Unknown YSM crypto version for file: " + file);
        if (ysmCryptoVersion == 1 || ysmCryptoVersion == 2) {
            try (var deserializer = new YSMFolderDeserializer(YesModelUtils.input(raw))) {
                return deserializer.deserialize();
            }
        }
        byte[] decrypted = YsmCrypt.decryptYsmFile(raw);
        try (var deserializer = new YSMBinaryDeserializer(decrypted)) {
            RawYsmModel rawModel = deserializer.deserializeKeepOpen();
            // The ordinary cache also carries export metadata from the footer.
            MessageDigest digest = newSha256();
            digest.update(BINARY_IMPORT_REVISION);
            digest.update(decrypted);
            rawModel.properties.sha256 = HexFormat.of().formatHex(digest.digest());
            deserializer.parseYSMFooter(rawModel);
            return rawModel;
        }
    }

    private static CatalogFile readCatalog(Path path) {
        if (!Files.isRegularFile(path)) return new CatalogFile();
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            CatalogFile catalog = GSON.fromJson(reader, CatalogFile.class);
            if (catalog == null || catalog.version != CATALOG_VERSION || catalog.models == null) return new CatalogFile();
            return catalog;
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.warn("Failed to read server model catalog", e);
            return new CatalogFile();
        }
    }

    static void writeCatalog(Path path, CatalogFile catalog) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
            GSON.toJson(catalog, writer);
        }
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String catalogKey(String sourceGroup, String modelId) {
        return sourceGroup + '|' + modelId;
    }

    private static SourceSnapshot snapshot(Path source, @Nullable SourceSnapshot previous, ConcurrentMap<String, SourceSnapshot> snapshots) throws IOException {
        return snapshot(source, previous, snapshots, "");
    }

    private static SourceSnapshot snapshot(Path source, @Nullable SourceSnapshot previous,
                                           ConcurrentMap<String, SourceSnapshot> snapshots, String importRevision) throws IOException {
        String cacheKey = importRevision + '\0' + source.toAbsolutePath().normalize();
        SourceSnapshot cached = snapshots.get(cacheKey);
        if (cached != null) return cached;

        SourceSnapshot current = new SourceSnapshot();
        MessageDigest aggregate = newSha256();
        if (!importRevision.isEmpty()) {
            aggregate.update(importRevision.getBytes(StandardCharsets.US_ASCII));
            aggregate.update((byte) 0);
        }
        if (Files.isRegularFile(source)) {
            addSourceFile(source, "$", previous, current, aggregate);
        } else {
            List<Path> files;
            try (Stream<Path> stream = Files.walk(source, FileVisitOption.FOLLOW_LINKS)) {
                files = stream.filter(Files::isRegularFile).sorted(Comparator.comparing(path -> source.relativize(path).toString())).toList();
            } catch (FileSystemLoopException e) {
                OpenYsmShowcase.LOGGER.warn("Symlink loop while snapshotting: " + source, e);
                files = List.of();
            }
            Map<Path, SourceFileState> parallel;
            try {
                parallel = files.parallelStream().collect(java.util.stream.Collectors.toConcurrentMap(file -> file, file -> {
                    try {
                        String relative = source.relativize(file).toString().replace('\\', '/');
                        SourceFileState old = previous != null && previous.files != null ? previous.files.get(relative) : null;
                        SourceFileState state = new SourceFileState();
                        state.size = Files.size(file);
                        state.modified = Files.getLastModifiedTime(file).toMillis();
                        if (old != null && old.size == state.size && old.modified == state.modified && old.sha256 != null) {
                            state.sha256 = old.sha256;
                        } else {
                            state.sha256 = hashFile(file);
                        }
                        return state;
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }));
            } catch (RuntimeException e) {
                if (e.getCause() instanceof IOException io) throw io;
                throw e;
            }
            for (Path file : files) {
                String relative = source.relativize(file).toString().replace('\\', '/');
                SourceFileState state = parallel.get(file);
                current.files.put(relative, state);
                aggregate.update(relative.getBytes(StandardCharsets.UTF_8));
                aggregate.update((byte) 0);
                aggregate.update(state.sha256.getBytes(StandardCharsets.US_ASCII));
                aggregate.update((byte) 0);
            }
        }
        current.fingerprint = HexFormat.of().formatHex(aggregate.digest());
        SourceSnapshot existing = snapshots.putIfAbsent(cacheKey, current);
        return existing != null ? existing : current;
    }

    private static void addSourceFile(Path file, String relative, @Nullable SourceSnapshot previous, SourceSnapshot current, MessageDigest aggregate) throws IOException {
        SourceFileState old = previous != null && previous.files != null ? previous.files.get(relative) : null;
        SourceFileState state = new SourceFileState();
        state.size = Files.size(file);
        state.modified = Files.getLastModifiedTime(file).toMillis();
        if (old != null && old.size == state.size && old.modified == state.modified && old.sha256 != null) {
            state.sha256 = old.sha256;
        } else {
            state.sha256 = hashFile(file);
        }
        current.files.put(relative, state);
        aggregate.update(relative.getBytes(StandardCharsets.UTF_8));
        aggregate.update((byte) 0);
        aggregate.update(state.sha256.getBytes(StandardCharsets.US_ASCII));
        aggregate.update((byte) 0);
    }

    private static String hashFile(Path file) throws IOException {
        MessageDigest digest = newSha256();
        byte[] buffer = new byte[65536];
        try (InputStream input = Files.newInputStream(file)) {
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Nullable
    private static ServerModelData restoreCachedModel(String modelId, @Nullable CachedModelMetadata cached, SourceSnapshot current, ModelScan scan, boolean isAuth) {
        if (cached == null || cached.source == null || cached.source.fingerprint == null || !cached.source.fingerprint.equals(current.fingerprint) || cached.auth != isAuth || cached.properties == null || cached.properties.sha256 == null || cached.properties.sha256.isEmpty()) return null;
        try {
            long[] hashes = YsmCrypt.calculateModelHashes(cached.properties.sha256, scan.key);
            String cacheFileName = String.format("%016x%016x", hashes[0], hashes[1]);
            Path cacheFile = scan.cacheDir.resolve(cacheFileName);
            if (!Files.isRegularFile(cacheFile, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(cacheFile) != cached.cacheSize || Files.getLastModifiedTime(cacheFile).toMillis() != cached.cacheModified) return null;

            RawYsmModel raw = new RawYsmModel();
            raw.metadata = cached.metadata != null ? cached.metadata : new RawYsmModel.RawMetadata();
            raw.properties = cached.properties;
            raw.footer = cached.footer != null ? cached.footer : new RawYsmModel.RawFooter();
            if (cached.translations != null) {
                cached.translations.forEach((locale, values) -> raw.languageFiles.put(locale, new RawYsmModel.RawLanguageFile("", values)));
            }
            ServerModelInfo info = ModelInfoMapper.buildModelInfo(raw, new MainModelInfo(cached.bones, cached.cubes, cached.faces));
            ServerAnimationInfo animations = new ServerAnimationInfo(cached.animations != null ? cached.animations : Collections.emptyMap(), cached.textures != null ? cached.textures : new String[0]);
            Object[] projectiles = cached.projectiles != null ? cached.projectiles : new String[0][];
            Object[] vehicles = cached.vehicles != null ? cached.vehicles : new String[0][];
            scan.validCacheFiles.add(cacheFileName);
            return new ServerModelData(modelId, animations, projectiles, vehicles, info, cached.customSkinModel, isAuth,
                    current.fingerprint);
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.warn("Failed to restore cached model metadata: " + modelId, e);
            return null;
        }
    }

    private static void registerModel(String key, String modelId, ServerModelData data, CachedModelMetadata metadata, SourceSnapshot current, ModelScan scan, boolean isAuth) {
        metadata.source = current;
        scan.models.put(modelId, data);
        scan.next.put(key, metadata);
        if (isAuth) scan.authIds.add(modelId);
    }

    private static void registerParsedModel(String key, String modelId, @Nullable RawYsmModel raw, SourceSnapshot source, ModelScan scan, boolean isAuth) {
        if (raw == null) return;
        ServerModelData data = processAndCacheModel(modelId, raw, source.fingerprint, scan, isAuth);
        if (data == null) {
            scan.failures.incrementAndGet();
            return;
        }
        scan.models.put(modelId, data);
        if (isAuth) scan.authIds.add(modelId);
        try {
            CachedModelMetadata metadata = createCachedMetadata(modelId, raw, source, scan, isAuth);
            scan.next.put(key, metadata);
        } catch (IOException e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.warn("Failed to cache model metadata: " + modelId, e);
        }
    }

    private static CachedModelMetadata createCachedMetadata(String modelId, RawYsmModel raw, SourceSnapshot source, ModelScan scan, boolean isAuth) throws IOException {
        CachedModelMetadata cached = new CachedModelMetadata();
        cached.source = source;
        cached.auth = isAuth;
        cached.customSkinModel = BundledModels.usesPlayerSkin(modelId);
        cached.metadata = copyMetadata(raw.metadata);
        cached.properties = copyProperties(raw.properties);
        cached.footer = copyFooter(raw.footer);

        if (raw.mainEntity.mainModel != null) {
            cached.bones = raw.mainEntity.mainModel.bones.size();
            for (RawYsmModel.RawBone bone : raw.mainEntity.mainModel.bones) {
                cached.cubes += bone.cubes.size();
                for (RawYsmModel.RawCube cube : bone.cubes) cached.faces += cube.faces.size();
            }
        }
        cached.animations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : raw.mainEntity.animationFiles.entrySet()) {
            cached.animations.put(entry.getKey(), entry.getValue().animations.keySet().toArray(new String[0]));
        }
        cached.translations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawLanguageFile> entry : raw.languageFiles.entrySet()) {
            cached.translations.put(entry.getKey(), new LinkedHashMap<>(entry.getValue().data));
        }
        cached.textures = raw.mainEntity.textures.keySet().toArray(new String[0]);
        cached.projectiles = raw.projectiles.stream().map(value -> value.matchIds != null ? value.matchIds : new String[0]).toArray(String[][]::new);
        cached.vehicles = raw.vehicles.stream().map(value -> value.matchIds != null ? value.matchIds : new String[0]).toArray(String[][]::new);

        long[] hashes = YsmCrypt.calculateModelHashes(raw.properties.sha256, scan.key);
        Path cacheFile = scan.cacheDir.resolve(String.format("%016x%016x", hashes[0], hashes[1]));
        cached.cacheSize = Files.size(cacheFile);
        cached.cacheModified = Files.getLastModifiedTime(cacheFile).toMillis();
        return cached;
    }

    private static RawYsmModel.RawMetadata copyMetadata(RawYsmModel.RawMetadata source) {
        RawYsmModel.RawMetadata copy = new RawYsmModel.RawMetadata();
        copy.name = source.name;
        copy.tips = source.tips;
        copy.licenseType = source.licenseType;
        copy.licenseDescription = source.licenseDescription;
        copy.links = new LinkedHashMap<>(source.links);
        for (RawYsmModel.RawMetadata.Author author : source.authors) {
            RawYsmModel.RawMetadata.Author item = new RawYsmModel.RawMetadata.Author();
            item.name = author.name;
            item.role = author.role;
            item.comment = author.comment;
            item.contacts = new LinkedHashMap<>(author.contacts);
            item.avatar = author.avatar;
            copy.authors.add(item);
        }
        return copy;
    }

    private static RawYsmModel.RawProperties copyProperties(RawYsmModel.RawProperties source) {
        RawYsmModel.RawProperties copy = new RawYsmModel.RawProperties();
        copy.sha256 = source.sha256;
        copy.widthScale = source.widthScale;
        copy.heightScale = source.heightScale;
        copy.defaultTexture = source.defaultTexture;
        copy.previewAnimation = source.previewAnimation;
        copy.isFree = source.isFree;
        copy.renderLayersFirst = source.renderLayersFirst;
        copy.allCutout = source.allCutout;
        copy.disablePreviewRotation = source.disablePreviewRotation;
        copy.guiNoLighting = source.guiNoLighting;
        copy.mergeMultilineExpr = source.mergeMultilineExpr;
        copy.guiForeground = source.guiForeground;
        copy.guiBackground = source.guiBackground;
        copy.extraAnimations = new LinkedHashMap<>(source.extraAnimations);
        copy.extraAnimationClassifies = new ArrayList<>(source.extraAnimationClassifies);
        copy.extraAnimationButtons = new ArrayList<>(source.extraAnimationButtons);
        return copy;
    }

    private static RawYsmModel.RawFooter copyFooter(RawYsmModel.RawFooter source) {
        RawYsmModel.RawFooter copy = new RawYsmModel.RawFooter();
        copy.version = source.version;
        copy.unkInt1 = source.unkInt1;
        copy.rand = source.rand;
        copy.time = source.time;
        copy.extra = source.extra;
        copy.unkInt2 = source.unkInt2;
        return copy;
    }

    private static void scanDirectoryPacks(Path searchRoot, String prefix, ModelScan scan) {
        if (searchRoot == null || !Files.isDirectory(searchRoot)) return;
        Set<FileVisitOption> options = scan.followLinks ? EnumSet.of(FileVisitOption.FOLLOW_LINKS)
                : EnumSet.noneOf(FileVisitOption.class);
        try (var stream = Files.walk(searchRoot, 1, options.toArray(FileVisitOption[]::new))) {
            stream.filter(Files::isDirectory).forEach(path -> {
                if (path.equals(searchRoot)) return;
                Path packJson = path.resolve("ysm-pack.json");
                if (Files.exists(packJson)) {
                    try {
                        Path assets = searchRoot.equals(ModelStoragePaths.CLIENT_BUILT) ? bundledAssets() : null;
                        if (assets != null && path.getFileName().toString().equals("misc")
                                && sameRegularFile(packJson, assets.resolve("misc/ysm-pack.json"))
                                && sameRegularFile(path.resolve("ysm-pack.png"), assets.resolve("misc/ysm-pack.png"))) return;
                        ServerPackInfo packData = new ServerPackInfo();
                        String rel = searchRoot.relativize(path).toString().replace('\\', '/');
                        packData.folderPath = prefix + rel + (rel.endsWith("/") ? "" : "/");

                        String jsonStr = Files.readString(packJson, StandardCharsets.UTF_8);
                        JsonObject json = JsonParser.parseString(jsonStr).getAsJsonObject();
                        if (json.has("name")) packData.name = json.get("name").getAsString();
                        if (json.has("description")) packData.description = json.get("description").getAsString();

                        if (json.has("lang") && json.get("lang").isJsonObject()) {
                            packData.lang = new HashMap<>();
                            JsonObject langObj = json.getAsJsonObject("lang");
                            for (Map.Entry<String, JsonElement> entry : langObj.entrySet()) {
                                if (entry.getValue().isJsonObject()) {
                                    Map<String, String> translations = new HashMap<>();
                                    for (Map.Entry<String, JsonElement> transEntry : entry.getValue().getAsJsonObject().entrySet()) {
                                        translations.put(transEntry.getKey(), transEntry.getValue().getAsString());
                                    }
                                    packData.lang.put(entry.getKey(), translations);
                                }
                            }
                        }

                        Path packPng = path.resolve("ysm-pack.png");
                        if (Files.exists(packPng)) {
                            byte[] data = Files.readAllBytes(packPng);
                            int[] dims = getPngDimensions(data);
                            packData.iconData = data;
                            packData.iconWidth = dims[0];
                            packData.iconHeight = dims[1];
                            packData.iconFormat = 2; // 2=PNG
                        }
                        scan.packs.put(packData.folderPath, packData);
                    } catch (Exception e) {
                        OpenYsmShowcase.LOGGER.error("Failed to load pack metadata: " + packJson, e);
                    }
                }
            });
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("Failed to walk directory for packs: " + searchRoot, e);
        }
    }

    private static int[] getPngDimensions(byte[] data) {
        if (data == null || data.length < 24) return new int[]{0, 0};
        if ((data[0] & 0xFF) != 0x89 || data[1] != 0x50 || data[2] != 0x4E || data[3] != 0x47) return new int[]{0, 0};
        int width = ((data[16] & 0xFF) << 24) | ((data[17] & 0xFF) << 16) | ((data[18] & 0xFF) << 8) | (data[19] & 0xFF);
        int height = ((data[20] & 0xFF) << 24) | ((data[21] & 0xFF) << 16) | ((data[22] & 0xFF) << 8) | (data[23] & 0xFF);
        return new int[]{width, height};
    }

    private static ServerModelData processAndCacheModel(String modelId, RawYsmModel model, String sourceFingerprint,
                                                        ModelScan scan, boolean isAuth) {
        String sha256 = model.properties.sha256;
        if (sha256 == null || sha256.isEmpty()) return null;

        try {
            long[] hashes = YsmCrypt.calculateModelHashes(sha256, scan.key);
            String cacheFileName = String.format("%016x%016x", hashes[0], hashes[1]);
            Path cacheFile = scan.cacheDir.resolve(cacheFileName);
            if (!scan.cacheDir.toFile().isDirectory()) {
                Files.createDirectories(scan.cacheDir);
            }
            boolean needsUpdate = true;
            if (Files.isSymbolicLink(cacheFile)) throw new IOException("Model cache entry is a symbolic link");
            if (Files.isRegularFile(cacheFile, LinkOption.NOFOLLOW_LINKS)) {
                byte[] existingData = Files.readAllBytes(cacheFile);
                if (YsmCrypt.verifyServerCache(existingData, hashes[0], hashes[1])) {
                    needsUpdate = false;
                }
            }
            if (needsUpdate) {
                byte[] encryptedCache;
                try (YSMByteBuf serialized = YSMBinarySerializer.serialize(model, 32, true)) {
                    io.netty.buffer.ByteBuf raw = serialized.getRawBuf();
                    if (raw.hasArray()) {
                        int off = raw.arrayOffset() + raw.readerIndex();
                        int len = raw.readableBytes();
                        encryptedCache = YsmCrypt.encryptServerCache(raw.array(), off, len, scan.key, hashes[0], hashes[1]);
                    } else {
                        encryptedCache = YsmCrypt.encryptServerCache(serialized.toArray(), scan.key, hashes[0], hashes[1]);
                    }
                }
                Files.write(cacheFile, encryptedCache, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            }
            scan.validCacheFiles.add(cacheFileName);

            boolean isCustomSkinModel = BundledModels.usesPlayerSkin(modelId);

            return mapToDataClass(modelId, model, sourceFingerprint, isAuth, isCustomSkinModel);
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("Failed to process and cache model: " + modelId, e);
            return null;
        }
    }


    private static ServerModelData mapToDataClass(String modelId, RawYsmModel raw, String sourceFingerprint,
                                                  boolean isAuth, boolean isCustomSkinModel) {
        ServerModelInfo serverModelInfo = ModelInfoMapper.buildModelInfo(raw);
        // Animations
        Map<String, String[]> animMap = new HashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> e : raw.mainEntity.animationFiles.entrySet()) {
            animMap.put(e.getKey(), e.getValue().animations.keySet().toArray(new String[0]));
        }
        String[] texArr = raw.mainEntity.textures.keySet().toArray(new String[0]);
        ServerAnimationInfo animInfo = new ServerAnimationInfo(animMap, texArr);

        // Sub Entities
        Object[] projectiles = raw.projectiles.stream().map(v -> v.matchIds != null ? v.matchIds : new String[0]).toArray();
        Object[] vehicles = raw.vehicles.stream().map(v -> v.matchIds != null ? v.matchIds : new String[0]).toArray();
        return new ServerModelData(modelId, animInfo, projectiles, vehicles, serverModelInfo, isCustomSkinModel, isAuth,
                sourceFingerprint);
    }

}
