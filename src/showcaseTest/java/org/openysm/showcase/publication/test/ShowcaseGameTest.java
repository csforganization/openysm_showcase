package org.openysm.showcase.publication.test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.LockSupport;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.model.ServerModelManager;

/** Drives real loopback clients in GameTest and, for modpacks with custom lifecycle hooks, ordinary dedicated mode. */
public final class ShowcaseGameTest implements DedicatedServerModInitializer {
    private static final List<String> STRESS_PUBLISHERS = List.of("Publisher", "LoadA", "LoadB", "LoadC");
    private static final List<String> ROLES = List.of(System.getProperty("showcase.test.roles", "Publisher,ViewerA,ViewerB").split(","));
    private static final List<String> INITIAL_ROLES = List.of(System.getProperty("showcase.test.initialRoles",
            String.join(",", ROLES)).split(","));
    private static final boolean CARPET_OWNER = Boolean.getBoolean("showcase.test.carpetOwner");
    private static final Map<String, String> LOCATIONS = Map.of(
            "Publisher", "0 81 0 0 0", "ViewerA", "0 81 -4 0 0", "ViewerB", "3 81 -4 25 0");
    private String lastAction = "";
    private String presence = "";
    private Boolean uploadsAllowed;

    @Override
    public void onInitializeServer() {
        if (!Boolean.getBoolean("showcase.test.regularDedicated")) return;
        if (Boolean.getBoolean("showcase.test.maidStorage")) CfsMaidStorageFixture.register();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            checkDedicated();
            if (server.usesAuthentication() || !"127.0.0.1".equals(server.getLocalIp())
                    || server.getPort() != Integer.getInteger("showcase.test.port")) {
                throw new IllegalStateException("Dedicated fixture must bind only to its isolated loopback port");
            }
            signalReady();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> poll(server, null));
    }

    private static void checkDedicated() {
        if (FabricLoader.getInstance().isModLoaded("openysm_showcase_server")
                && ShowcaseGameTest.class.getClassLoader().getResource("org/openysm/showcase/NativeLibLoader.class") != null) {
            throw new IllegalStateException("Dedicated distribution includes the client renderer loader");
        }
    }

    private static void signalReady() {
        Signals.write("server-ready", "127.0.0.1:" + Integer.getInteger("showcase.test.port"));
    }

    @GameTest(maxTicks = 24_000)
    public void realLoopbackClients(GameTestHelper helper) throws Exception {
        MinecraftServer server = helper.getLevel().getServer();
        checkDedicated();
        server.setUsesAuthentication(false);
        if (Boolean.getBoolean("showcase.test.wideMaidTracking")) {
            server.getPlayerList().setViewDistance(7);
        }
        server.getConnection().startTcpServerListener(InetAddress.getByName("127.0.0.1"),
                Integer.getInteger("showcase.test.port"));
        signalReady();
        helper.succeedWhen(() -> {
            // GameTestServer sprints by default. Give external clients time to load and tick.
            LockSupport.parkNanos(50_000_000L);
            if (!poll(server, helper)) helper.fail("waiting for launcher assertions");
        });
    }

    // helper is null for the ordinary dedicated fixture, which does not schedule GameTest-only actions.
    private boolean poll(MinecraftServer server, GameTestHelper helper) {
        if (Signals.has("passed")) return true;
        if (!Signals.has("server-joined")) {
            if (!INITIAL_ROLES.stream().allMatch(name -> server.getPlayerList().getPlayer(name) != null)) return false;
            for (String role : INITIAL_ROLES) {
                ServerPlayer player = server.getPlayerList().getPlayer(role);
                if (CARPET_OWNER) {
                    if (helper != null || !INITIAL_ROLES.equals(List.of("Publisher"))
                            || !player.getClass().getName().equals("carpet.patches.EntityPlayerMPFake")) {
                        throw new IllegalStateException("Expected the server-only Carpet maid owner");
                    }
                } else if (!(player.connection.getRemoteAddress() instanceof InetSocketAddress addr)
                        || !addr.getAddress().isLoopbackAddress()) {
                    throw new IllegalStateException("Expected TCP loopback for " + role);
                }
                if (Commands.LEVEL_ADMINS.check(player.permissions())) {
                    throw new IllegalStateException("Fixture client joined with OP permissions: " + role);
                }
            }
            Signals.write("server-joined", CARPET_OWNER ? "Carpet owner" : INITIAL_ROLES.size() + " non-OP TCP loopback peers");
        }
        String current = String.join(" ", server.getPlayerList().getPlayers().stream()
                .map(player -> player.getGameProfile().name()).sorted().toList());
        if (!current.equals(presence)) {
            presence = current;
            Signals.write("server-presence", current);
        }
        if (Boolean.getBoolean("showcase.test.uploadPolicy")) {
            boolean currentUploads = ServerConfig.getShowcaseLimits().uploads();
            if (uploadsAllowed == null || currentUploads != uploadsAllowed) {
                uploadsAllowed = currentUploads;
                Signals.write("server-uploads-allowed", Boolean.toString(currentUploads));
            }
        }
        String action = Signals.read("server-action");
        if (!action.isEmpty() && !action.equals(lastAction)) {
            if (action.startsWith("maid-recover ")) {
                if (!recoverMaids(server, action.split(" "))) return false;
            } else if (action.startsWith("maid-crash-check ")) {
                String[] ids = action.split(" ");
                if (helper != null) throw new IllegalStateException("Crash check requires the isolated dedicated fixture");
                if (!CfsResurrectionFixture.checkCrash(server, java.util.UUID.fromString(ids[1]),
                        java.util.UUID.fromString(ids[2]), java.util.UUID.fromString(ids[3]),
                        java.util.UUID.fromString(ids[4]))) return false;
            } else if (action.startsWith("maid-resurrection ")) {
                if (helper != null) throw new IllegalStateException("Maid retry requires the isolated dedicated fixture");
                var nether = server.getLevel(net.minecraft.world.level.Level.NETHER);
                if (nether == null) throw new IllegalStateException("Missing Nether for maid retry");
                nether.setChunkForced(0, 0, true);
                if (!nether.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.ZERO.pack())) return false;
                apply(server, action.split(" "));
            } else if (action.startsWith("maid-storage-")) {
                if (helper != null || !Boolean.getBoolean("showcase.test.maidStorage")) {
                    throw new IllegalStateException("Storage probe requires its isolated dedicated fixture");
                }
                if (action.equals("maid-storage-prepare")) {
                    if (!CfsMaidStorageFixture.prepare(server)) return false;
                } else if (action.startsWith("maid-storage-check ")) {
                    if (!CfsMaidStorageFixture.checkReload(server, action.split(" "))) return false;
                } else throw new IllegalStateException("Unknown storage probe action");
            } else if (action.startsWith("maid-pace ")) {
                if (helper == null) throw new IllegalStateException("maid-pace requires the Fabric GameTest fixture");
                paceMaid(helper, server, action.substring("maid-pace ".length()));
            } else {
                apply(server, action.split(" "));
            }
            lastAction = action;
            Signals.write("server-applied", action);
        }
        if (!Signals.has("done")) return false;
        Signals.write("passed", CARPET_OWNER ? "Server-only maid fixture" : INITIAL_ROLES.size() + " TCP loopback peers verified by dedicated Fabric fixture");
        return true;
    }

    private static void paceMaid(GameTestHelper helper, MinecraftServer server, String pace) {
        var level = server.overworld();
        int id = Integer.parseInt(Signals.read("maid-ids").split(" ")[0]);
        if (!(level.getEntity(id) instanceof net.minecraft.world.entity.TamableAnimal maid)) {
            throw new IllegalStateException("Missing staged maid " + id);
        }
        if (pace.equals("jump") || pace.equals("jump-forward")) {
            // NoAI suppresses travel, leaving the replica with an impulse but no actual ascent.
            var start = maid.position();
            maid.setNoAi(false);
            maid.jumpFromGround();
            if (pace.equals("jump-forward")) maid.setDeltaMovement(maid.getDeltaMovement().add(0, 0, 0.15));
            maid.needsSync = true;
            helper.runAfterDelay(20, () -> {
                if (!maid.onGround()) throw new IllegalStateException("Test maid did not land");
                maid.setNoAi(true);
                maid.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                maid.setPos(start);
                maid.needsSync = true;
                Signals.write("maid-paced", pace);
            });
            return;
        }
        // A long straight fast segment lets the real tracker interpolate at running speed.
        // Run down the visible stage rather than widening the sideways camera sweep.
        boolean fast = pace.startsWith("fast ");
        if (!fast && !pace.startsWith("walk ")) throw new IllegalArgumentException("Unknown pace " + pace);
        double speed = fast ? 0.36 : 0.10;
        int leg = fast ? 11 : 5;
        int duration = leg * 2 * (fast ? 5 : 10);
        for (int tick = 1; tick <= duration; tick++) {
            double step = (tick - 1) % (2 * leg) < leg ? speed : -speed;
            var delta = fast ? new net.minecraft.world.phys.Vec3(0, 0, step)
                    : new net.minecraft.world.phys.Vec3(-step, 0, 0);
            helper.runAfterDelay(tick, () -> {
                maid.move(net.minecraft.world.entity.MoverType.SELF, delta);
                maid.needsSync = true;
            });
        }
        helper.runAfterDelay(duration + 1, () -> Signals.write("maid-paced", pace));
    }

    private static boolean recoverMaids(MinecraftServer server, String[] input) {
        var level = server.overworld();
        var owner = server.getPlayerList().getPlayer("Publisher");
        var ids = new java.util.ArrayList<String>();
        for (int i = 1; i < input.length; i++) {
            var maid = level.getEntity(java.util.UUID.fromString(input[i]));
            if (!(maid instanceof net.minecraft.world.entity.TamableAnimal animal) || !animal.isOwnedBy(owner)) {
                return false;
            }
            ids.add(Integer.toString(maid.getId()));
        }
        Signals.write("maid-ids", String.join(" ", ids));
        return true;
    }

    private static net.minecraft.world.entity.TamableAnimal spawnCrowdMaid(MinecraftServer server, java.util.UUID subject, double x, double z) {
        var level = server.overworld();
        var owner = server.getPlayerList().getPlayer("ViewerA");
        var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getValue(
                net.minecraft.resources.Identifier.parse("touhou_little_maid:maid"));
        if (type == null || !(type.create(level, EntitySpawnReason.TRIGGERED)
                instanceof net.minecraft.world.entity.TamableAnimal maid)) {
            throw new IllegalStateException("Crowd scenario requires the real maid entity");
        }
        if (subject != null) maid.setUUID(subject);
        maid.setPos(x, 81, z);
        maid.setYRot(180);
        maid.tame(owner);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        if (!level.addFreshEntity(maid)) throw new IllegalStateException("Could not stage crowd maid " + subject);
        return maid;
    }

    private static void apply(MinecraftServer server, String... input) {
        String action = input[0];
        switch (action) {
            case "lod-player-stage" -> {
                command(server, "forceload add -8 -16 8 27");
                command(server, "fill -9 80 -16 9 80 27 minecraft:smooth_stone");
                command(server, "fill -9 81 -16 9 88 27 minecraft:air");
                command(server, "gamerule minecraft:spawn_mobs false");
                command(server, "time set noon");
                command(server, "tp ViewerA 0.0 81.0 0.0 0 4");
                command(server, "tp Publisher 1.5 81.0 14.0 180 0");
                command(server, "attribute ViewerA minecraft:camera_distance base set 12");
            }
            case "crowd-camera" -> {
                var level = server.overworld();
                command(server, "forceload add -8 -4 8 27");
                for (int x = -1; x <= 0; x++) for (int z = -1; z <= 1; z++) level.getChunk(x, z);
                command(server, "fill -9 80 -4 9 80 27 minecraft:smooth_stone");
                command(server, "fill -9 81 -4 9 85 27 minecraft:air");
                command(server, "gamerule minecraft:spawn_mobs false");
                command(server, "time set noon");
                command(server, "tp ViewerA 0.0 81.0 0.0 0 4");
            }
            case "crowd-warm" -> spawnCrowdMaid(server, null, 2.5, 6.5);
            case "crowd-hide" -> command(server, "tp ViewerA 0.0 81.0 0.0 180 4");
            case "crowd-reveal" -> command(server, "tp ViewerA 0.0 81.0 0.0 0 4");
            case "crowd-spawn" -> {
                for (int i = 1; i < input.length; i++) {
                    int index = i - 2;
                    var maid = spawnCrowdMaid(server, java.util.UUID.fromString(input[i]),
                            index < 0 ? -2 : (index % 6 - 2.5) * 2.1, index < 0 ? 5 : 12 + index / 6 * 3);
                    if (Boolean.getBoolean("showcase.test.crowdMotion")) {
                        if (i == 4) maid.setInSittingPose(true);
                        if (i == 10) {
                            var level = server.overworld();
                            var mount = EntityTypes.MINECART.create(level, EntitySpawnReason.TRIGGERED);
                            if (mount == null) throw new IllegalStateException("Missing crowd fixture mount");
                            mount.setPos(maid.getX(), maid.getY(), maid.getZ());
                            mount.setNoGravity(true);
                            if (!level.addFreshEntity(mount) || !maid.startRiding(mount, true, true)) {
                                throw new IllegalStateException("Could not mount a crowd fixture maid");
                            }
                        }
                    }
                }
            }
            case "maid-stage" -> {
                var level = server.overworld();
                command(server, "forceload add 8 8");
                command(server, "forceload add 520 8");
                level.getChunk(0, 0);
                level.getChunk(1, 0);
                level.getChunk(32, 0);
                command(server, "fill 3 80 3 20 80 13 minecraft:glass");
                command(server, "fill 3 81 3 20 86 13 minecraft:air");
                command(server, "setblock 520 80 8 minecraft:glass");
                command(server, "fill 520 81 8 520 84 8 minecraft:air");
                for (String name : INITIAL_ROLES) {
                    var player = server.getPlayerList().getPlayer(name);
                    player.setGameMode(GameType.CREATIVE);
                    player.getAbilities().flying = true;
                    player.onUpdateAbilities();
                }
                command(server, "execute in minecraft:overworld run tp Publisher 8.0 81.25 5.7 0 18");
                if (INITIAL_ROLES.contains("ViewerA")) command(server, "execute in minecraft:overworld run tp ViewerA 8.0 81.25 4.7 0 14");
            }
            case "maid-creative-check" -> {
                var player = server.getPlayerList().getPlayer("Publisher");
                if (player != null) {
                    var stack = player.getInventory().getItem(0);
                    var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
                    Signals.write("maid-creative-slot", id + "=" + stack.getCount());
                }
            }
            case "maid-resurrection", "maid-crash" -> {
                if (!Boolean.getBoolean("showcase.test.regularDedicated")) {
                    throw new IllegalStateException("CFS resurrection requires the isolated dedicated fixture");
                }
                CfsResurrectionFixture.run(server, input[0].equals("maid-crash"),
                        java.util.Arrays.stream(input).skip(1).map(java.util.UUID::fromString).toList());
            }
            case "maid-spawn" -> {
                var level = server.overworld();
                var owner = server.getPlayerList().getPlayer("Publisher");
                var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getValue(
                        net.minecraft.resources.Identifier.parse("touhou_little_maid:maid"));
                var ids = new java.util.ArrayList<String>();
                for (double x : new double[]{7.05, 8.95}) {
                    if (type == null || !(type.create(level, EntitySpawnReason.TRIGGERED)
                            instanceof net.minecraft.world.entity.TamableAnimal maid)) {
                        throw new IllegalStateException("Native maid entity type is missing");
                    }
                    maid.setPos(x, 81, 8.5);
                    maid.tame(owner);
                    maid.setNoAi(true);
                    maid.setPersistenceRequired();
                    if (!maid.isOwnedBy(owner) || !level.addFreshEntity(maid)) {
                        throw new IllegalStateException("Could not spawn real owned maid");
                    }
                    ids.add(Integer.toString(maid.getId()));
                }
                Signals.write("maid-ids", String.join(" ", ids));
            }
            case "maid-sit", "maid-stand", "maid-distance", "maid-untrack", "maid-return" -> {
                var level = server.overworld();
                var id = Integer.parseInt(Signals.read("maid-ids").split(" ")[0]);
                if (!(level.getEntity(id) instanceof net.minecraft.world.entity.TamableAnimal maid)) {
                    throw new IllegalStateException("Missing staged maid " + id);
                }
                switch (action) {
                    case "maid-sit" -> maid.setInSittingPose(true);
                    case "maid-stand" -> maid.setInSittingPose(false);
                    case "maid-distance", "maid-untrack", "maid-return" -> {
                        double x = switch (action) {
                            case "maid-distance" -> 13.9;
                            case "maid-untrack" -> 520.5;
                            default -> 7.05;
                        };
                        command(server, "execute in minecraft:overworld run tp " + maid.getUUID() + " " + x + " 81 8.5");
                        // A same-section move need not wake the GameTest server's entity tracker.
                        maid.needsSync = true;
                        if (level.getEntity(maid.getUUID()) != maid || Math.abs(maid.getX() - x) > 0.01) {
                            throw new IllegalStateException("Maid " + maid.getUUID() + " did not move to x=" + x + ": " + maid.position());
                        }
                    }
                }
            }
            case "maid-late-near" -> command(server, "execute in minecraft:overworld run tp ViewerB 8.0 81.25 4.0 0 14");
            case "maid-cake", "maid-cake-finish" -> {
                var maid = server.overworld().getEntity(Integer.parseInt(Signals.read("maid-ids").split(" ")[0]));
                boolean tempting = action.equals("maid-cake");
                ((net.minecraft.world.entity.Mob) maid).setNoAi(!tempting);
                command(server, "item replace entity Publisher weapon.mainhand with " + (tempting ? "minecraft:cake" : "minecraft:air"));
                command(server, "tp " + maid.getUUID() + " 7.05 81 8.5");
                command(server, "tp Publisher 12.0 81.25 8.5 90 15");
                if (tempting) command(server, "tp ViewerA 8.5 81.25 4.4 0 15");
                else {
                    command(server, "tp Publisher 8.0 81.25 5.7 0 18");
                    command(server, "tp ViewerA 6.1 81.25 5.7 0 18");
                }
                maid.needsSync = true;
            }
            case "maid-health" -> {
                var maid = (net.minecraft.world.entity.LivingEntity) server.overworld().getEntity(Integer.parseInt(Signals.read("maid-ids").split(" ")[0]));
                maid.setHealth(Float.parseFloat(input[1]));
            }
            case "maid-mount" -> {
                var level = server.overworld();
                var maid = level.getEntity(Integer.parseInt(Signals.read("maid-ids").split(" ")[0]));
                var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getValue(net.minecraft.resources.Identifier.parse(input[1]));
                var mount = type.create(level, EntitySpawnReason.TRIGGERED);
                if (mount == null || maid == null) throw new IllegalStateException("Missing fixture mount");
                mount.setPos(7.05, 81, 8.5);
                mount.setNoGravity(true);
                if (input[1].endsWith(":chair")) {
                    try {
                        mount.getClass().getMethod("setMountedHeight", float.class).invoke(mount, 0.75f);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException("Fixture chair has no mount height control", e);
                    }
                }
                if (!level.addFreshEntity(mount) || !maid.startRiding(mount, true, true)) throw new IllegalStateException("Fixture mount failed");
                Signals.write("maid-mount-id", Integer.toString(mount.getId()));
            }
            case "maid-dismount" -> {
                var level = server.overworld();
                var maid = level.getEntity(Integer.parseInt(Signals.read("maid-ids").split(" ")[0]));
                maid.stopRiding();
                var mount = level.getEntity(Integer.parseInt(Signals.read("maid-mount-id")));
                if (mount != null) mount.discard();
                command(server, "tp " + maid.getUUID() + " 7.05 81 8.5");
            }
            case "maid-player-in-view" -> {
                command(server, "execute in minecraft:overworld run tp Publisher 8.25 81.25 10.0 180 15");
                command(server, "execute in minecraft:overworld run tp ViewerA 8.0 81.25 4.5 0 12");
            }
            case "maid-refocus" -> {
                command(server, "execute in minecraft:overworld run tp Publisher 8.0 81.25 5.7 0 18");
                command(server, "execute in minecraft:overworld run tp ViewerA 6.1 81.25 5.7 0 18");
            }
            case "maid-arrow", "maid-cutover-arrow" -> {
                var level = server.overworld();
                boolean second = action.equals("maid-cutover-arrow");
                int id = Integer.parseInt(Signals.read("maid-ids").split(" ")[second ? 1 : 0]);
                var maid = level.getEntity(id);
                var arrow = EntityTypes.ARROW.create(level, EntitySpawnReason.TRIGGERED);
                if (maid == null || arrow == null) throw new IllegalStateException("Missing maid or fixture arrow");
                arrow.setPos(7.05, 82.4, 8.5);
                arrow.setNoGravity(true);
                arrow.setOwner(maid);
                if (!level.addFreshEntity(arrow)) throw new IllegalStateException("Could not spawn maid-owned arrow");
                Signals.write(second ? "maid-cutover-arrow-id" : "maid-arrow-id", Integer.toString(arrow.getId()));
            }
            case "maid-warm-distance" -> {
                // Keep this Liequan maid paired within its native tracking range while the camera faces away.
                server.overworld().getChunk(0, -4);
                command(server, "execute in minecraft:overworld run tp ViewerA 7.05 81.25 -60 180 0");
            }
            case "maid-viewer-away" -> command(server, "execute in minecraft:overworld run tp ViewerA 520.5 81.25 8.5 0 0");
            case "maid-viewer-return" -> command(server, "execute in minecraft:overworld run tp ViewerA 6.1 81.25 5.7 0 18");
            case "maid-save" -> command(server, "save-all flush");
            case "maid-diagnose" -> {
                var level = server.overworld();
                var report = new StringBuilder("Maid stage server diagnostics\n");
                for (String role : ROLES) {
                    var player = server.getPlayerList().getPlayer(role);
                    report.append(role).append('=').append(player == null ? "offline" : player.level().dimension()
                            + " " + player.position()).append('\n');
                }
                for (String id : Signals.read("maid-ids").split(" ")) {
                    if (id.isEmpty()) continue;
                    var maid = level.getEntity(Integer.parseInt(id));
                    report.append("maid ").append(id).append('=').append(maid == null ? "unloaded" : maid.position()
                            + " tracked by " + net.fabricmc.fabric.api.networking.v1.PlayerLookup.tracking(maid).stream()
                            .map(player -> player.getGameProfile().name()).toList()).append('\n');
                }
                Signals.write("maid-diagnostics", report.toString());
            }
            case "stage" -> {
                for (int x = -1; x <= 0; x++) {
                    for (int z = -1; z <= 0; z++) server.overworld().getChunk(x, z);
                }
                command(server, "fill -8 80 -8 8 80 8 minecraft:glass");
                for (String role : ROLES) server.getPlayerList().getPlayer(role).setGameMode(GameType.CREATIVE);
                command(server, "tp Publisher " + LOCATIONS.get("Publisher"));
                command(server, "execute in minecraft:the_nether run tp ViewerA 352 140 352 0 0");
                command(server, "execute in minecraft:the_nether run tp ViewerB 352 140 352 0 0");
                requireViewerDimensions(server, Level.NETHER);
                server.getPlayerList().getPlayer("ViewerA").getAbilities().flying = true;
                server.getPlayerList().getPlayer("ViewerA").onUpdateAbilities();
                server.getPlayerList().getPlayer("ViewerB").getAbilities().flying = true;
                server.getPlayerList().getPlayer("ViewerB").onUpdateAbilities();
            }
            case "near-viewer-a" -> command(server, "execute in minecraft:overworld run tp ViewerA " + LOCATIONS.get("ViewerA"));
            case "near" -> {
                command(server, "execute in minecraft:overworld run tp ViewerA " + LOCATIONS.get("ViewerA"));
                command(server, "execute in minecraft:overworld run tp ViewerB " + LOCATIONS.get("ViewerB"));
                requireViewerDimensions(server, Level.OVERWORLD);
            }
            case "cache-positions" -> {
                command(server, "tp Publisher -1.2 81 0 180 0");
                command(server, "tp ViewerA 0 81 -5 0 0");
                command(server, "tp ViewerB 1.2 81 0 180 0");
            }
            case "stress-stage" -> {
                apply(server, "stage");
                for (int i = 0; i < STRESS_PUBLISHERS.size(); i++) {
                    String name = STRESS_PUBLISHERS.get(i);
                    command(server, "gamemode creative " + name);
                    command(server, "execute in minecraft:overworld run tp " + name + " " + (-3 + i * 2) + " 81 1 180 0");
                }
            }
            case "stress-away" -> {
                for (String name : List.of("ViewerA", "ViewerB")) {
                    command(server, "execute in minecraft:the_nether run tp " + name + " 352 140 352 0 0");
                }
                requireViewerDimensions(server, Level.NETHER);
            }
            case "stress-near" -> {
                command(server, "execute in minecraft:overworld run tp ViewerA -0.6 81 -6 0 0");
                command(server, "execute in minecraft:overworld run tp ViewerB 0.6 81 -6 0 0");
                requireViewerDimensions(server, Level.OVERWORLD);
            }
            case "io-stats" -> writeIoStats(server);
            case "hide" -> command(server, "effect give Publisher minecraft:invisibility 300 0 true");
            case "away" -> {
                command(server, "tp ViewerA 0 81 -4 180 0");
                command(server, "tp ViewerB 3 81 -4 180 0");
            }
            case "reveal" -> command(server, "effect clear Publisher minecraft:invisibility");
            case "commands" -> {
                var root = server.getCommands().getDispatcher().getRoot();
                if (root.getChild("openysm_showcase") == null || root.getChild("ysm") != null) {
                    throw new IllegalStateException("Standalone server command leaked or missing");
                }
                var catalog = org.openysm.showcase.model.ServerModelManager.getServerModelInfo();
                if (!catalog.containsKey("showcase-directory") || catalog.containsKey("old-data-model")) {
                    throw new IllegalStateException("Standalone server indexed the wrong data directory: " + catalog.keySet());
                }
            }
            case "catalog-reload" -> command(server, "openysm_showcase model reload");
            case "catalog-expect-failure" -> {
                var before = org.openysm.showcase.model.ServerModelManager.getServerModelInfo();
                if (!org.openysm.showcase.model.ServerModelManager.loadModels(result -> {
                    boolean preserved = !result.isSuccess() && result.getErrorMessage() != null
                            && before == org.openysm.showcase.model.ServerModelManager.getServerModelInfo()
                            && before.containsKey("reload-fixture") && server.isSameThread();
                    Signals.write("directory-refused", preserved ? "preserved" : "changed");
                })) throw new AssertionError("Could not schedule the interrupted directory scan");
            }
            case "catalog-scope" -> {
                if (input[1].equals("startup")) {
                    var oldRoot = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                            .resolve("openysm_showcase");
                    var oldScope = oldRoot.resolve("server-scope");
                    var oldRecord = oldRoot.resolve("saved-looks/old-record.json");
                    var newRoot = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                            .resolve("openysm_showcase_server");
                    try {
                        if (!java.nio.file.Files.readString(oldScope).equals("11111111-1111-4111-8111-111111111111")
                                || !java.nio.file.Files.readString(oldRecord).equals("{\"name\":\"legacy-only\"}")
                                || !java.nio.file.Files.isRegularFile(newRoot.resolve("server-scope"))
                                || java.nio.file.Files.readString(newRoot.resolve("server-scope")).equals(
                                        java.nio.file.Files.readString(oldScope))
                                || java.nio.file.Files.exists(newRoot.resolve("saved-looks/old-record.json"))) {
                            throw new IllegalStateException("Old world appearance state was modified or imported");
                        }
                        Signals.write("legacy-world-state", "preserved");
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("Could not verify legacy world state remains untouched", e);
                    }
                }
                var catalog = ServerModelManager.getServerModelInfo();
                if (!catalog.containsKey("directory-fixture") || catalog.containsKey("server-auth-fixture")
                        || !catalog.containsKey("//openysm-builtin/misc/1_alex")
                        || catalog.containsKey("server-private-fixture") || catalog.containsKey("server-built-fixture")
                        || catalog.containsKey("server-reload-fixture") != input[1].equals("added")) {
                    throw new IllegalStateException("Unexpected server catalog during " + input[1] + ": " + catalog.keySet());
                }
                var root = server.getCommands().getDispatcher().getRoot().getChild("openysm_showcase");
                if (root == null || root.getChild("auth") != null) {
                    throw new IllegalStateException("Removed authorization command is still registered");
                }
            }
            case "directory" -> command(server, "openysm_showcase model set Publisher showcase-directory surface");
            case "force-directory-fixture" -> command(server, "openysm_showcase model set ViewerA directory-fixture surface");
            case "clear-directory-fixture" -> command(server, "openysm_showcase model clear ViewerA");
            case "outline-probe" -> {
                var player = server.getPlayerList().getPlayer("Publisher");
                var stack = net.minecraft.world.item.Items.ELYTRA.getDefaultInstance();
                if (!input[1].equals("standard")) stack.remove(net.minecraft.core.component.DataComponents.EQUIPPABLE);
                boolean clear = input[1].equals("clear");
                player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, clear ? net.minecraft.world.item.ItemStack.EMPTY : stack);
                player.setShoulderParrotLeft(clear ? java.util.Optional.empty() : java.util.Optional.of(
                        net.minecraft.world.entity.animal.parrot.Parrot.Variant.values()[0]));
                if (input[1].equals("glowing")) {
                    command(server, "team add outlineProbe");
                    command(server, "team modify outlineProbe color aqua");
                    command(server, "team join outlineProbe Publisher");
                }
                player.setGlowingTag(input[1].equals("glowing"));
                if (clear) command(server, "team remove outlineProbe");
            }
            case "attachments" -> {
                var publisher = server.getPlayerList().getPlayer("Publisher");
                var level = server.overworld();
                var cart = EntityTypes.MINECART.create(level, EntitySpawnReason.TRIGGERED);
                var arrow = EntityTypes.ARROW.create(level, EntitySpawnReason.TRIGGERED);
                if (publisher == null || cart == null || arrow == null) {
                    throw new IllegalStateException("Could not create fixture attachments");
                }
                cart.setPos(0, 81, 1);
                arrow.setPos(-1, 82, 0);
                arrow.setNoGravity(true);
                arrow.setOwner(publisher);
                if (!level.addFreshEntity(cart) || !level.addFreshEntity(arrow)
                        || !publisher.startRiding(cart, true, true)) {
                    throw new IllegalStateException("Could not spawn fixture attachments or mount the cart");
                }
                Signals.write("attachments", cart.getId() + " " + arrow.getId());
            }
            case "dismount" -> server.getPlayerList().getPlayer("Publisher").stopRiding();
            case "ownerless" -> changeProjectileOwner(server, null);
            case "restore-owner" -> changeProjectileOwner(server, "Publisher");
            case "swap-owner" -> changeProjectileOwner(server, "ViewerB");
            case "experience-spawnpoint" -> {
                // Spawn inside the observers' current view. Moving anybody after Respawn can repair a missing pairing.
                var target = server.getPlayerList().getPlayer(input[1]);
                var pos = new BlockPos(Integer.parseInt(input[2]), Integer.parseInt(input[3]), Integer.parseInt(input[4]));
                target.setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(target.level().dimension(),
                        pos, target.getYRot(), 0), true), false);
            }
            case "experience-kill" -> command(server, "kill " + input[1]);
            case "motion-face-east" -> {
                command(server, "tp Publisher 0.0 81 0.0 -90 0");
                command(server, "tp ViewerA 2 81 -6 0 0");
                command(server, "tp ViewerB 4 81 -6 0 0");
            }
            case "motion-flight" -> {
                var publisher = server.getPlayerList().getPlayer("Publisher");
                publisher.setGameMode(GameType.CREATIVE);
                publisher.getAbilities().flying = Boolean.parseBoolean(input[1]);
                publisher.onUpdateAbilities();
                if (publisher.getAbilities().flying) command(server, "tp Publisher 0 85 0 180 0");
            }
            case "motion-flight-retrack" -> command(server, "execute in minecraft:overworld run tp ViewerA 3 81 -4 35 0");
            case "motion-health" -> {
                var publisher = server.getPlayerList().getPlayer("Publisher");
                publisher.getFoodData().setFoodLevel(6);
                publisher.setHealth(Float.parseFloat(input[1]));
            }
            case "experience-distant-viewer" -> {
                for (int x = 11; x <= 12; x++) {
                    for (int z = -1; z <= 0; z++) server.overworld().getChunk(x, z);
                }
                command(server, "fill 184 80 -8 200 80 8 minecraft:glass");
                command(server, "tp ViewerB 192 81 -4 0 0");
            }
            case "experience-dimension" -> command(server, "execute in minecraft:the_nether run tp Publisher 352 140 352 0 0");
            case "experience-near" -> {
                command(server, "execute in minecraft:overworld run tp Publisher 0 81 0 180 0");
                command(server, "execute in minecraft:overworld run tp ViewerA 3 81 -4 35 0");
                command(server, "execute in minecraft:overworld run tp ViewerB 0 81 -4 0 0");
            }
            case "settings-disconnect" -> server.getPlayerList().getPlayer("ViewerA").connection
                    .disconnect(Component.literal("Showcase settings reconnect test"));
            case "settings-observe" -> {
                command(server, "execute in minecraft:overworld run tp Publisher 0 81 0 180 0");
                command(server, "execute in minecraft:overworld run tp ViewerA " + LOCATIONS.get("ViewerA"));
                command(server, "execute in minecraft:overworld run tp ViewerB 3 81 -4 90 0");
            }
            case "settings-listen" -> {
                try {
                    server.getConnection().startTcpServerListener(InetAddress.getByName("127.0.0.1"),
                            Integer.parseInt(input[1]));
                } catch (IOException error) {
                    throw new IllegalStateException("Could not start the second fixture listener", error);
                }
            }
            case "far" -> command(server, "execute in minecraft:the_nether run tp ViewerA 352 140 352 0 0");
            case "op", "op-viewer-a", "op-publisher" -> {
                String target = action.equals("op") ? "ViewerB" : action.equals("op-publisher") ? "Publisher" : "ViewerA";
                ServerPlayer player = server.getPlayerList().getPlayer(target);
                server.getPlayerList().op(new NameAndId(player.getGameProfile()),
                        Optional.of(LevelBasedPermissionSet.OWNER), Optional.empty());
                if (!Commands.LEVEL_ADMINS.check(player.permissions())) {
                    throw new IllegalStateException("Fixture OP promotion failed");
                }
            }
            case "deop", "deop-viewer-a", "deop-publisher" -> {
                String target = action.equals("deop") ? "ViewerB" : action.equals("deop-publisher") ? "Publisher" : "ViewerA";
                ServerPlayer player = server.getPlayerList().getPlayer(target);
                server.getPlayerList().deop(new NameAndId(player.getGameProfile()));
                if (Commands.LEVEL_ADMINS.check(player.permissions())) {
                    throw new IllegalStateException("Fixture OP removal failed");
                }
            }
            default -> throw new IllegalStateException("Unknown GameTest action: " + action);
        }
    }

    private static void writeIoStats(MinecraftServer server) {
        try {
            var registry = org.openysm.showcase.publication.server.ShowcaseServer.class.getDeclaredField("SERVERS");
            registry.setAccessible(true);
            var state = ((java.util.Map<?, ?>) registry.get(null)).get(server);
            var transferField = state.getClass().getDeclaredField("transfers");
            transferField.setAccessible(true);
            var transfers = transferField.get(state);
            var snapshotMethod = transfers.getClass().getDeclaredMethod("ioStats");
            snapshotMethod.setAccessible(true);
            var snapshot = snapshotMethod.invoke(transfers);
            var text = new StringBuilder();
            for (String field : List.of("physicalWindows", "coalescedWindows", "reusedWindows", "readBytes",
                    "directValidations", "stagedValidations", "bufferedUploadBytes", "peakBufferedUploadBytes")) {
                var accessor = snapshot.getClass().getDeclaredMethod(field);
                accessor.setAccessible(true);
                text.append(field).append('=').append(accessor.invoke(snapshot)).append('\n');
            }
            Signals.write("server-io-stats", text.toString());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read server delivery counters", e);
        }
    }

    private static void changeProjectileOwner(MinecraftServer server, String role) {
        int id = Integer.parseInt(Signals.read("attachments").split(" ")[1]);
        if (!(server.overworld().getEntity(id) instanceof net.minecraft.world.entity.projectile.Projectile arrow)) {
            throw new IllegalStateException("Fixture arrow no longer exists");
        }
        var owner = role == null ? null : server.getPlayerList().getPlayer(role);
        arrow.setOwner(owner);
    }

    private static void requireViewerDimensions(MinecraftServer server, net.minecraft.resources.ResourceKey<Level> dimension) {
        for (String name : List.of("ViewerA", "ViewerB")) {
            if (!server.getPlayerList().getPlayer(name).level().dimension().equals(dimension)) {
                throw new IllegalStateException("Could not move " + name + " to " + dimension.identifier());
            }
        }
    }

    private static void command(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
    }
}
