package org.openysm.showcase.publication.test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.publication.LookProtocol.MaidAppearance;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.server.ShowcaseServer;

/** Ordinary dedicated CFS: native death, owner looting, and the registered altar recipe's entity output. */
final class CfsResurrectionFixture {
    private static final Identifier MAID = Identifier.parse("touhou_little_maid:maid");
    private static final Identifier FILM = Identifier.parse("touhou_little_maid:film");
    private static final Identifier TOMB = Identifier.parse("touhou_little_maid:tombstone");
    private static final ResourceKey<Recipe<?>> RECIPE = ResourceKey.create(Registries.RECIPE,
            Identifier.parse("touhou_little_maid:reborn_maid"));
    private static final String MODEL = "cfs-resurrection";
    private static final String TEXTURE = "surface";

    private CfsResurrectionFixture() {}

    private enum Outcome { PENDING, EXPIRED, IMMEDIATE, DIMENSION }
    private record Revival(UUID target, String report) {}

    static void run(MinecraftServer server, UUID first, UUID second, boolean crash, UUID acrossDimension) {
        try {
            var mod = FabricLoader.getInstance().getModContainer("touhou_little_maid").orElseThrow();
            require(mod.getMetadata().getVersion().getFriendlyString().equals("1.0.24+mc26.2"),
                    "This fixture expects pinned Tsumugi 1.0.24+mc26.2");
            int days = ServerConfig.getMaidDeathLookExpiryDays();
            require(days > 0, "This fixture requires a positive maid death expiry");
            ServerPlayer owner = server.getPlayerList().getPlayer("Publisher");
            ServerLevel level = server.overworld();
            require(owner != null && owner.level() == level, "Missing staged maid owner");
            var state = ((Map<?, ?>) field(ShowcaseServer.class, "SERVERS").get(null)).get(server);
            require(state != null, "Missing live Showcase server state");
            Object maids = field(state.getClass(), "maids").get(state);
            Object files = field(state.getClass(), "files").get(state);
            Object saved = field(files.getClass(), "saved").get(files);
            Method snapshot = method(saved.getClass(), "maidSnapshot", UUID.class);
            Path records = server.getWorldPath(LevelResource.ROOT).resolve("openysm_showcase_server/saved-looks");
            var recipe = server.getRecipeManager().byKey(RECIPE).orElseThrow().value();
            require(recipe.getClass().getName().equals("com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe"),
                    "The registered reborn recipe is not Tsumugi's AltarRecipe");
            Revival fresh = revive(level, owner, new BlockPos(7, 81, 10), first, Outcome.PENDING, days,
                    recipe, maids, saved, snapshot, records);
            if (crash) {
                // Same flags as save-all flush; save the first entity before the second is ever spawned.
                require(server.saveEverything(true, true, true), "Could not flush the first revived entity");
                Revival immediate = revive(level, owner, new BlockPos(13, 81, 10), second, Outcome.IMMEDIATE, days,
                        recipe, maids, saved, snapshot, records);
                Signals.write("maid-crash-pairs", first + " " + fresh.target() + " " + second + " " + immediate.target());
                // Only the isolated test JVM receives this action; do not run Fabric's stop callback or save again.
                Runtime.getRuntime().halt(73);
                return;
            }
            Revival aged = revive(level, owner, new BlockPos(13, 81, 10), second, Outcome.EXPIRED, days,
                    recipe, maids, saved, snapshot, records);
            if (acrossDimension != null) {
                var transferred = revive(level, owner, new BlockPos(17, 81, 10), acrossDimension, Outcome.DIMENSION, days,
                        recipe, maids, saved, snapshot, records);
                Signals.write("maid-dimension-pending", acrossDimension + " " + transferred.target());
            }
            Signals.write("maid-resurrection", "Tsumugi 1.0.24+mc26.2: native death -> looted tombstone film -> "
                    + "registered AltarRecipe.spawnOutputEntity (expiry " + days + " real-world day(s)).\n"
                    + fresh.report() + aged.report());
        } catch (ReflectiveOperationException | IOException failure) {
            throw new IllegalStateException("Could not verify the CFS resurrection fixture", failure);
        }
    }

    private static Revival revive(ServerLevel level, ServerPlayer owner, BlockPos pos, UUID old, Outcome outcome,
                                  int days, Recipe<?> recipe, Object maids, Object saved, Method snapshot, Path records)
            throws ReflectiveOperationException, IOException {
        var type = BuiltInRegistries.ENTITY_TYPE.getValue(MAID);
        require(type != null && MAID.equals(BuiltInRegistries.ENTITY_TYPE.getKey(type)), "Missing native maid type");
        var maid = (TamableAnimal) type.create(level, EntitySpawnReason.TRIGGERED);
        require(maid != null, "Could not create native maid");
        maid.setUUID(old);
        maid.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        maid.tame(owner);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        require(level.addFreshEntity(maid) && maid.isOwnedBy(owner), "Could not spawn original owned maid");

        Object original = snapshot.invoke(saved, old);
        Path oldPath = record(records, old);
        require(original != null && !read(oldPath).has("maidDeath"), "Expected a live confirmed DIRECTORY seed");
        Field deathField = field(original.getClass(), "maidDeath");
        require(deathField.get(original) == null, "The seed was already marked dead");
        Method appearance = method(maids.getClass(), "appearance", TamableAnimal.class, original.getClass());
        requireDirectory((MaidAppearance) appearance.invoke(maids, maid, original), maid);
        long beforeDeath = System.currentTimeMillis();
        maid.kill(level);
        require(!maid.isAlive(), "Vanilla lethal damage did not kill the native maid");

        var tombs = level.getEntitiesOfClass(Entity.class, new AABB(pos).inflate(1),
                entity -> TOMB.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())));
        require(tombs.size() == 1, "Expected one tombstone from native death; found " + tombs.size());
        Entity tomb = tombs.getFirst();
        require(tomb.interact(owner, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction() && tomb.isRemoved(),
                "Owner could not loot the native tombstone");
        ItemStack film = takeFilm(owner);
        JsonObject record = read(oldPath);
        JsonObject marker = record.getAsJsonObject("maidDeath");
        require(marker != null && marker.get("subject").getAsString().equals(old.toString())
                && marker.get("owner").getAsString().equals(owner.getUUID().toString()),
                "Death did not persist proof for the original maid and owner");
        long recorded = marker.get("millis").getAsLong();
        require(recorded >= beforeDeath && recorded <= System.currentTimeMillis(), "Death did not record wall-clock time");
        Object pending = snapshot.invoke(saved, old);
        var pendingLook = (MaidAppearance) appearance.invoke(maids, maid, pending);
        Method removalRevision = method(maids.getClass(), "liveRevision", UUID.class, original.getClass());
        require(pendingLook.mode() == Mode.VANILLA && pendingLook.revision() > (long) method(original.getClass(), "revision").invoke(original)
                        && (long) removalRevision.invoke(maids, old, pending) >= pendingLook.revision(),
                "Retirement must cover the death-marked revision even if the old playback binding remains");
        UUID token = UUID.fromString(marker.get("token").getAsString());
        var custom = film.get(DataComponents.CUSTOM_DATA);
        require(custom != null && custom.copyTag().getStringOr("openysm_showcase:maid_death", "").equals(old + "/" + token),
                "Looted native film does not carry the persisted Showcase proof");
        if (outcome == Outcome.EXPIRED) {
            // Age both copies of the already-produced marker, preserving film, token and owner. No clock changes.
            Object dead = deathField.get(snapshot.invoke(saved, old));
            require(dead != null, "Missing live death marker to age");
            var constructor = dead.getClass().getDeclaredConstructor(UUID.class, UUID.class, UUID.class, long.class);
            constructor.setAccessible(true);
            long aged = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days) - 1_000;
            marker.addProperty("millis", aged);
            Files.writeString(oldPath, record.toString());
            deathField.set(snapshot.invoke(saved, old), constructor.newInstance(old, owner.getUUID(), token, aged));
        }

        List<ItemStack> inputs = List.of(film, new ItemStack(Items.LAPIS_LAZULI), new ItemStack(Items.GOLD_INGOT),
                new ItemStack(Items.REDSTONE), new ItemStack(Items.IRON_INGOT), new ItemStack(Items.COAL));
        require(matches(recipe, CraftingInput.of(3, 2, inputs), level), "Real ingredients did not match reborn_maid");
        BlockPos output = pos.offset(0, 0, 2);
        Path held = oldPath.resolveSibling(oldPath.getFileName() + ".held");
        if (outcome == Outcome.PENDING || outcome == Outcome.DIMENSION) Files.move(oldPath, held);
        try {
            recipe.getClass().getMethod("spawnOutputEntity", ServerLevel.class, BlockPos.class, List.class)
                    .invoke(recipe, level, output, inputs);
        } finally {
            if (outcome == Outcome.PENDING || outcome == Outcome.DIMENSION) Files.move(held, oldPath);
        }
        var spawned = level.getEntitiesOfClass(TamableAnimal.class, new AABB(output).inflate(0.5),
                animal -> animal.getType() == type && animal.isAlive());
        require(spawned.size() == 1, "Altar did not add exactly one live native maid; found " + spawned.size());
        TamableAnimal revived = spawned.getFirst();
        UUID target = revived.getUUID();
        require(!target.equals(old) && revived.isOwnedBy(owner) && level.getEntity(target) == revived,
                "Altar did not add a new same-owner maid UUID");
        if (outcome == Outcome.PENDING || outcome == Outcome.DIMENSION) {
            require(snapshot.invoke(saved, old) != null && snapshot.invoke(saved, target) == null,
                    "Failed rebind must leave the old record pending and the native entity alive");
            if (outcome == Outcome.DIMENSION) {
                var nether = level.getServer().getLevel(Level.NETHER);
                require(nether != null, "Missing Nether for dimension retry");
                revived.setNoAi(true);
                revived.setNoGravity(true);
                Entity moved = revived.teleport(new TeleportTransition(nether, new Vec3(8.5, 140, 8.5), Vec3.ZERO,
                        0, 0, TeleportTransition.DO_NOTHING));
                require(moved instanceof TamableAnimal && moved != revived && revived.isRemoved()
                                && target.equals(moved.getUUID()) && nether.getEntity(target) == moved,
                        "The real dimension transfer must replace the pending entity instance");
                return new Revival(target, "");
            }
            holdRetryUntilAfterShutdown(maids, old, revived, deathField.get(pending));
            Signals.write("maid-stop-pending", old + "\n" + target + "\n" + MODEL + "\n" + TEXTURE + "\n");
            return new Revival(target, "PENDING UNTIL STOP: " + old + " -> " + target + "; native maid alive.\n");
        }
        require(snapshot.invoke(saved, old) == null && Files.notExists(oldPath), "Previous Showcase record was not retired");
        Object transferred = snapshot.invoke(saved, target);
        MaidAppearance current = (MaidAppearance) appearance.invoke(maids, revived, transferred);
        if (outcome == Outcome.IMMEDIATE) {
            require(transferred != null && deathField.get(transferred) == null && Files.isRegularFile(record(records, target)),
                    "Immediate rebind must commit the look before the entity is saved");
            requireDirectory(current, revived);
            return new Revival(target, "");
        }
        require(transferred == null && Files.notExists(record(records, target)) && current.model().isEmpty()
                && current.texture().isEmpty() && current.mode() == ServerConfig.getShowcaseDefaultMaidMode(),
                "Expired maid resurrected with a Showcase appearance");
        return new Revival(target, "EXPIRED: " + old + " -> " + target
                + "; old record retired; no transferred appearance (native maid alive).\n");
    }

    static boolean checkCrash(MinecraftServer server, UUID first, UUID firstTarget, UUID second, UUID secondTarget) {
        var level = server.overworld();
        if (!level.areEntitiesLoaded(ChunkPos.ZERO.pack())) return false;
        try {
            var state = ((Map<?, ?>) field(ShowcaseServer.class, "SERVERS").get(null)).get(server);
            var maids = field(state.getClass(), "maids").get(state);
            var files = field(state.getClass(), "files").get(state);
            var saved = field(files.getClass(), "saved").get(files);
            var snapshot = method(saved.getClass(), "maidSnapshot", UUID.class);
            var pending = snapshot.invoke(saved, first);
            var orphan = snapshot.invoke(saved, secondTarget);
            var owner = server.getPlayerList().getPlayer("Publisher");
            if (!(level.getEntity(firstTarget) instanceof TamableAnimal maid) || !maid.isAlive()
                    || owner == null || !maid.isOwnedBy(owner)) {
                throw new IllegalStateException("The flushed first maid did not survive the abrupt restart");
            }
            require(pending != null && field(pending.getClass(), "maidDeath").get(pending) != null
                            && snapshot.invoke(saved, firstTarget) == null,
                    "Expected the first look to stay on the death-marked UUID after restart");
            require(level.getEntity(secondTarget) == null && snapshot.invoke(saved, second) == null
                            && orphan != null && field(orphan.getClass(), "maidDeath").get(orphan) == null,
                    "Expected the second look to survive as a live record without a saved entity");
            Signals.write("maid-crash-restart", "ENTITY-FIRST: " + firstTarget + " survived; look remains dead at " + first + ".\n"
                    + "LOOK-FIRST: " + secondTarget + " has a live look record but no entity; old record " + second + " absent.\n");
            return true;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not verify the CFS crash fixture after restart", failure);
        }
    }

    @SuppressWarnings("unchecked")
    private static void holdRetryUntilAfterShutdown(Object maids, UUID subject, TamableAnimal maid, Object death)
            throws ReflectiveOperationException {
        var retries = (Map<UUID, Object>) field(maids.getClass(), "pendingRevivals").get(maids);
        Object retry = retries.get(subject);
        require(retry != null, "Initial failure must have enqueued a real retry");
        var constructor = retry.getClass().getDeclaredConstructor(UUID.class, death.getClass(), long.class, int.class);
        constructor.setAccessible(true);
        int attempts = field(retry.getClass(), "attemptsLeft").getInt(retry);
        // Move only the regular tick deadline; the production shutdown callback must perform the rebind.
        retries.put(subject, constructor.newInstance(maid.getUUID(), death, System.nanoTime() + TimeUnit.HOURS.toNanos(1), attempts));
    }

    @SuppressWarnings("unchecked") // The registered recipe was confirmed to be Tsumugi's CraftingInput altar recipe.
    private static boolean matches(Recipe<?> recipe, CraftingInput input, ServerLevel level) {
        return ((Recipe<CraftingInput>) recipe).matches(input, level);
    }

    private static ItemStack takeFilm(ServerPlayer owner) {
        var inventory = owner.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var item = inventory.getItem(slot);
            if (FILM.equals(BuiltInRegistries.ITEM.getKey(item.getItem()))) return inventory.removeItem(slot, 1);
        }
        throw new IllegalStateException("Native tombstone loot did not contain a maid film");
    }

    private static void requireDirectory(MaidAppearance look, TamableAnimal maid) {
        require(look.maid().equals(maid.getUUID()) && look.entityId() == maid.getId() && look.mode() == Mode.PUBLIC
                && look.model().equals(MODEL) && look.texture().equals(TEXTURE), "Unexpected directory appearance: " + look);
    }

    private static Path record(Path directory, UUID maid) {
        return directory.resolve("maid-" + maid + ".json");
    }

    private static JsonObject read(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> type, String name, Class<?>... args) throws ReflectiveOperationException {
        Method method = type.getDeclaredMethod(name, args);
        method.setAccessible(true);
        return method;
    }

    private static void require(boolean condition, String failure) {
        if (!condition) throw new IllegalStateException(failure);
    }
}
