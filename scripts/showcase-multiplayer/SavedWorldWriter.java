package org.openysm.showcase.publication.server;

import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.resource.pojo.RawYsmModel;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Use only the tested server and its own core to create a full, disposable world. */
public final class SavedWorldWriter {
    public static void main(String[] args) throws Exception {
        if (args.length == 5 && args[0].equals("--directory-drafts")) {
            var store = new ShowcaseMotionStore(Path.of(args[1]), true);
            UUID player = UUID.fromString(args[2]);
            saveDraft(store, new ShowcaseMotionStore.Scope(player, false, new ShowcaseMotionStore.Body("catalog-shared", args[3])));
            saveDraft(store, new ShowcaseMotionStore.Scope(player, false, new ShowcaseMotionStore.Body("catalog-zip", args[4])));
            store.flush();
            return;
        }
        Path world = Files.createDirectory(Path.of(args[0]));
        var files = ShowcaseFiles.open(world);
        try {
            var saved = files.saved;
            var model = new RawYsmModel();
            model.mainEntity.mainModel = new RawYsmModel.RawGeometry();
            model.properties.defaultTexture = "skin";
            var texture = new RawYsmModel.RawTexture();
            texture.name = "skin";
            texture.width = texture.height = 2;
            texture.imageFormat = -1;
            texture.data = new byte[16];
            new Random(args[1].hashCode()).nextBytes(texture.data);
            model.mainEntity.textures.put("skin", texture);
            // The writer can put a numeric weight directly before a MoLang one.
            // Both the validating and materializing readers must accept the same LOOK.
            var clips = new RawYsmModel.RawAnimationFile();
            var first = new RawYsmModel.RawAnimation();
            first.name = "extra1";
            first.length = 1f;
            first.blendWeight = 0.7f;
            var second = new RawYsmModel.RawAnimation();
            second.name = "extra2";
            second.loopMode = 1;
            second.length = 2f;
            second.blendWeight = "v.test";
            clips.animations.put(first.name, first);
            clips.animations.put(second.name, second);
            model.mainEntity.animationFiles.put("main", clips);
            UUID blob = UUID.randomUUID(), player = UUID.randomUUID(), maid = UUID.randomUUID(), dead = UUID.randomUUID();
            var desc = LookPackage.pack(model, saved.packagePath(blob), 1 << 20, 8 << 20);
            var entry = new ShowcaseSavedLooks.Entry("test_" + args[1], "skin", blob, desc, null, LookProtocol.Mode.PUBLIC);
            check(saved.put(player, new ShowcaseSavedLooks.Entry(entry.model(), "skin", blob, desc, "Guest")));
            check(saved.put(UUID.randomUUID(), new ShowcaseSavedLooks.Entry("catalog-shared", "surface", null, null, "Alice")));
            check(saved.putMaid(maid, entry));
            check(saved.putMaid(dead, entry));
            check(saved.putMaid(UUID.randomUUID(), new ShowcaseSavedLooks.Entry("", "", null, null, null, LookProtocol.Mode.VANILLA)));
            check(saved.recordMaidDeath(dead, player, System.currentTimeMillis()) != null);
            var subjects = new ArrayList<>(List.of(player, maid));
            UUID bot = UUID.nameUUIDFromBytes("OfflinePlayer:ProbeBot".getBytes(StandardCharsets.UTF_8));
            check(saved.putMaid(bot, entry.forBot()));
            subjects.add(bot);
            // One shared body, 1,020 players, three maids, and a bot reach the combined limit.
            for (int i = 2; i < 1020; i++) {
                check(saved.put(UUID.randomUUID(), new ShowcaseSavedLooks.Entry(entry.model(), "skin", blob, desc, "Guest" + i)));
            }
            check(!saved.put(UUID.randomUUID(), new ShowcaseSavedLooks.Entry(entry.model(), "skin", blob, desc, "Guest1020")));
            var store = new ShowcaseMotionStore(saved.directory, true);
            for (UUID id : subjects) {
                var scope = new ShowcaseMotionStore.Scope(id, !id.equals(player), new ShowcaseMotionStore.Body("", desc.sha256()));
                saveDraft(store, scope);
            }
            store.flush();
        } finally {
            check(files.close().get(30, TimeUnit.SECONDS));
        }
    }

    private static void saveDraft(ShowcaseMotionStore store, ShowcaseMotionStore.Scope scope) {
        store.captureAction(scope, new LookProtocol.Playback("extra2", 7, -1, true, Map.of()), 100);
        store.captureLock(scope, true);
        var values = Map.of("v.test", 0.07f, "v.style", "夏夜");
        store.captureValues(scope, Map.of(), values, values);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Server could not save the fixture");
    }
}
