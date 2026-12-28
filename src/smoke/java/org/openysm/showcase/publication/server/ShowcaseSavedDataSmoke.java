package org.openysm.showcase.publication.server;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Offline upgrade check. Only the disposable copy may be opened by the server's writable stores. */
public final class ShowcaseSavedDataSmoke {
    private static final String STORAGE = "openysm_showcase_server";
    private static final Gson GSON = new Gson();

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args[0].isBlank()) throw new IllegalArgumentException("Provide -PsavedWorld=<world>");
        for (String arg : args) check(Path.of(arg).resolve(STORAGE));
    }

    private static void check(Path source) throws Exception {
        Path world = Files.createTempDirectory("showcase-upgrade-");
        try {
            Path records = world.resolve(STORAGE).resolve("saved-looks");
            Path original = source.resolve("saved-looks");
            require(Files.isDirectory(source, NOFOLLOW_LINKS) && Files.isDirectory(original, NOFOLLOW_LINKS),
                    "Missing Showcase world data");
            Files.createDirectories(records);
            copy(source.resolve("server-scope"), records.getParent());
            int expectedRecords = 0, expectedBodies = 0, extras = 0;
            var copied = new ArrayList<String>();
            try (var paths = Files.newDirectoryStream(original)) {
                for (Path path : paths) {
                    String name = path.getFileName().toString();
                    if (ShowcaseFiles.bodyId(name) != null) expectedBodies++;
                    else if (ShowcaseSavedLooks.recordId(name) != null) expectedRecords++;
                    else if (!name.equals("motion.json")) {
                        extras++;
                        continue;
                    }
                    copy(path, records);
                    copied.add(name);
                }
            }
            if (extras != 0) System.out.printf("Skipped %d files outside the saved-looks naming scheme. Check any renamed records separately.%n", extras);
            var scope = ShowcaseFiles.readScope(source.resolve("server-scope"));
            int players = 0, bots = 0, maids = 0, deaths = 0, drafts = 0;
            Map<UUID, LookPackage.VerifiedBody> verified = new HashMap<>();
            // Open twice so a cleanup that removes a still-referenced body fails the same check.
            for (int pass = 0; pass < 2; pass++) {
                var files = ShowcaseFiles.open(world);
                try {
                    var saved = files.saved;
                    require(scope.equals(files.scope) && saved.complete(), "Scope or saved appearance index changed");
                    players = saved.snapshots().size();
                    bots = (int) saved.maidSnapshots().values().stream().filter(s -> s.entry().carpetBot()).count();
                    maids = saved.maidSnapshots().size() - bots;
                    deaths = (int) saved.maidSnapshots().values().stream().filter(ShowcaseSavedLooks.Snapshot::awaitingMaidRevival).count();
                    require(players + maids + bots == expectedRecords, "Some records were not loaded");
                    Set<UUID> bodies = new HashSet<>();
                    checkRecords(saved, saved.snapshots(), false, bodies, verified);
                    checkRecords(saved, saved.maidSnapshots(), true, bodies, verified);
                    require(bodies.size() == expectedBodies, "Unreferenced saved bodies");
                    drafts = checkMotion(records);
                } finally {
                    require(files.close().get(30, TimeUnit.SECONDS), "Session cleanup failed");
                }
            }
            require(Files.mismatch(source.resolve("server-scope"), records.getParent().resolve("server-scope")) == -1,
                    "World identity file changed");
            for (String name : copied) {
                require(Files.mismatch(records.resolve(name), original.resolve(name)) == -1, "Saved file changed on reopen");
            }
            System.out.printf("Saved data PASS players=%d maids=%d bots=%d pending=%d bodies=%d drafts=%d opens=2%n",
                    players, maids, bots, deaths, expectedBodies, drafts);
        } finally {
            try (var paths = Files.walk(world)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void copy(Path source, Path directory) throws IOException {
        require(Files.isRegularFile(source, NOFOLLOW_LINKS), "Expected a regular file");
        try (var stream = Files.newInputStream(source, NOFOLLOW_LINKS)) {
            Files.copy(stream, directory.resolve(source.getFileName()));
        }
    }

    private static void checkRecords(ShowcaseSavedLooks saved, Map<UUID, ShowcaseSavedLooks.Snapshot> records,
                                     boolean maid, Set<UUID> bodies, Map<UUID, LookPackage.VerifiedBody> verified) throws IOException {
        for (var row : records.entrySet()) {
            var snapshot = row.getValue();
            var entry = snapshot.entry();
            var file = saved.directory.resolve((maid ? "maid-" : "") + row.getKey() + ".json");
            var data = GSON.fromJson(Files.readString(file), JsonObject.class);
            require(entry.equals(GSON.fromJson(data, ShowcaseSavedLooks.Entry.class)), "Changed saved selection");
            if (maid && data.has("maidDeath")) {
                var death = GSON.fromJson(data.get("maidDeath"), ShowcaseSavedLooks.MaidDeath.class);
                // Earlier versions also consumed a marker by atomically moving it to a different UUID.
                require(death.subject().equals(row.getKey()) ? death.equals(saved.maidDeath(row.getKey()))
                        : !snapshot.awaitingMaidRevival(), "Changed revival status");
            }
            if (!maid && data.has("lastOnlineMillis")) {
                require(snapshot.lastOnlineMillis() == data.get("lastOnlineMillis").getAsLong(), "Changed activity time");
            }
            if (entry.body() == null) continue;
            require(saved.references(entry.blob()), "Missing saved body reference");
            var path = saved.packagePath(entry.blob());
            require(Files.size(path) == entry.body().packedBytes(), "Changed saved body size");
            bodies.add(entry.blob());
            var body = verified.get(entry.blob());
            if (body == null) {
                body = LookPackage.verifyBody(path, LookProtocol.MAX_PACKED, entry.body().unpackedBytes());
                require(body.descriptor().equals(entry.body()), "Saved body failed verification");
                try (var stream = Files.newInputStream(path)) {
                    LookPackage.readExact(stream, entry.body().packedBytes(), entry.body().unpackedBytes());
                }
                verified.put(entry.blob(), body);
            }
            require(body.descriptor().equals(entry.body()), "Shared body metadata mismatch");
            require(entry.texture().isEmpty() || body.textures().contains(entry.texture()), "Missing saved texture");
        }
    }

    private static int checkMotion(Path directory) throws IOException {
        var file = directory.resolve("motion.json");
        if (Files.notExists(file)) return 0;
        var store = new ShowcaseMotionStore(directory, true);
        require(!store.readOnly(), "Motion state is damaged or uses an unsupported format");
        var data = GSON.fromJson(Files.readString(file), JsonObject.class);
        var drafts = data.getAsJsonArray("drafts");
        for (var item : drafts) {
            var row = item.getAsJsonObject();
            var scope = GSON.fromJson(row.get("scope"), ShowcaseMotionStore.Scope.class);
            var draft = row.getAsJsonObject("draft");
            var actual = store.restore(scope, 0, true);
            require(actual.locked() == draft.get("locked").getAsBoolean(), "Changed action lock");
            // Motion and wire numbers are single-precision. Compare their exact float values,
            // not a decimal parsed as a double against a float widened back to a double.
            var values = draft.getAsJsonObject("values");
            require(actual.values().keySet().equals(values.keySet()), "Changed variable keys");
            for (var value : values.entrySet()) {
                var expected = value.getValue().getAsJsonPrimitive();
                Object stored = actual.values().get(value.getKey());
                require(expected.isNumber() ? Float.valueOf(expected.getAsFloat()).equals(stored)
                        : expected.isString() && expected.getAsString().equals(stored), "Changed saved variable");
            }
            if (draft.has("action")) {
                var action = draft.getAsJsonObject("action");
                int ticks = action.get("duration").getAsInt();
                require(actual.resumed() && actual.action().equals(action.get("name").getAsString())
                        && actual.hold() == action.get("hold").getAsBoolean()
                        && actual.start() == Math.max(-LookProtocol.MAX_ACTION_TICKS, -action.get("elapsed").getAsLong())
                        && actual.end() == (ticks == 0 ? -1 : actual.start() + ticks), "Changed saved action");
            } else require(actual.action().isEmpty(), "Unexpected saved action");
        }
        return drafts.size();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
