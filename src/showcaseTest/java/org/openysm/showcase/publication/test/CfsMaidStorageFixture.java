package org.openysm.showcase.publication.test;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.EntityLoadData;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/** Test-only marker: compare ordinary world reload with native Liequan item storage. */
public final class CfsMaidStorageFixture {
    private static final Identifier MARKER_ID = Identifier.parse("openysm_showcase_test:maid_storage_probe");
    private static final String RECOVERY_KEY = "openysm_showcase_server:maid_recovery";
    private static final String WORLD_KEY = "openysm_showcase_test:region_only";
    private static final AttachmentType<String> WRITE_PROOF = AttachmentRegistry.create(Identifier.parse(WORLD_KEY));
    private static final Set<UUID> WRITTEN_PROOFS = new HashSet<>(); // test server thread only
    private record RegionProof(UUID writer, String marker) {}

    private static final UUID WRITER = UUID.randomUUID();
    private static final AttachmentType<RegionProof> READ_PROOF = AttachmentRegistry.create(
            Identifier.parse("openysm_showcase_test:region_read"));
    private static final ThreadLocal<ServerLevel> REGION_DECODE = new ThreadLocal<>();
    private static final AttachmentType<String> MARKER = AttachmentRegistry.createPersistent(MARKER_ID, Codec.STRING);
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private static final Identifier MAID = id("maid");
    private static final Identifier MINECART = Identifier.parse("minecraft:minecart");
    private static final String TRANSFER = "dimension-transfer";

    private CfsMaidStorageFixture() {}

    static void register() {
        require(FabricLoader.getInstance().isModLoaded("touhoulittlemaid-liequan"), "Storage fixture requires Liequan");
        Signals.write("maid-storage-writer", WRITER.toString());
    }

    static boolean prepare(MinecraftServer server) {
        var level = server.overworld();
        var nether = nether(server);
        nether.setChunkForced(0, 0, true);
        if (!nether.areEntitiesLoaded(ChunkPos.ZERO.pack())) return false;
        var owner = owner(server);

        var photo = spawn(level, owner, new BlockPos(8, 81, 9), "photo");
        var slab = spawn(level, owner, new BlockPos(10, 81, 9), "slab");
        var control = spawn(level, owner, new BlockPos(13, 81, 11), "control");
        var mounted = spawn(level, owner, new BlockPos(13, 81, 7), "mounted");
        var cartType = BuiltInRegistries.ENTITY_TYPE.getValue(MINECART);
        require(cartType != null && MINECART.equals(BuiltInRegistries.ENTITY_TYPE.getKey(cartType)), "Missing minecart type");
        var cart = cartType.create(level, EntitySpawnReason.TRIGGERED);
        require(cart != null, "Missing vanilla minecart");
        cart.setPos(13.5, 81, 7.5);
        cart.setNoGravity(true);
        require(level.addFreshEntity(cart) && mounted.startRiding(cart, true, true), "Could not mount the test maid");
        require(server.saveEverything(true, true, true), "Could not flush the original world records");
        require(WRITTEN_PROOFS.containsAll(List.of(control.getUUID(), slab.getUUID(), photo.getUUID(), mounted.getUUID())),
                "Every original entity record, including the passenger, must receive the world-only marker");

        // Aim at the nearest maid so the native camera ray captures the intended target.
        var camera = stack("camera");
        owner.setItemInHand(HAND, camera);
        owner.lookAt(EntityAnchorArgument.Anchor.EYES, photo.getBoundingBox().getCenter());
        camera.getItem().use(level, owner, HAND);
        require(photo.isRemoved(), "The native camera did not capture its target");
        var photoItem = take(owner, id("photo"));
        var fromPhoto = release(level, owner, photo, photoItem, new BlockPos(6, 80, 11), "photo");

        owner.setItemInHand(HAND, stack("smart_slab_empty"));
        slab.interact(owner, HAND, Vec3.ZERO);
        require(slab.isRemoved() && BuiltInRegistries.ITEM.getKey(owner.getItemInHand(HAND).getItem())
                .equals(id("smart_slab_has_maid")), "The native empty slab did not capture its target");
        var fromSlab = release(level, owner, slab, owner.getItemInHand(HAND), new BlockPos(10, 80, 11), "slab");

        var transferred = teleport(level, nether, owner);
        Signals.write("maid-storage-prepared", String.join(" ", idOf(control), idOf(fromSlab), idOf(fromPhoto),
                idOf(mounted), cart.getUUID().toString(), idOf(transferred)));
        return true;
    }

    static boolean checkReload(MinecraftServer server, String[] ids) {
        var level = server.overworld();
        var nether = nether(server);
        // Wait for the players' overworld chunk and the forced Nether chunk to finish loading entities.
        if (!level.areEntitiesLoaded(ChunkPos.ZERO.pack()) || !nether.areEntitiesLoaded(ChunkPos.ZERO.pack())) return false;
        var owner = owner(server);
        UUID previousWriter = UUID.fromString(ids[7]);
        require(!WRITER.equals(previousWriter), "Reload must run in a different JVM");
        var version = FabricLoader.getInstance().getModContainer("touhoulittlemaid-liequan").orElseThrow()
                .getMetadata().getVersion().getFriendlyString();
        var report = new StringBuilder("CFS Liequan ").append(version).append(" normal world reload, writer ")
                .append(previousWriter).append(", reader ").append(WRITER).append(".\n");
        var paths = List.of("control", "slab", "photo", "mounted");
        for (int i = 0; i < paths.size(); i++) {
            var uuid = UUID.fromString(ids[i + 1]);
            var path = paths.get(i);
            if (!(level.getEntity(uuid) instanceof TamableAnimal maid) || !maid.isAlive() || !maid.isOwnedBy(owner)
                    || !((EntityLoadData) maid).isLoadedFromDisk() || !path.equals(marker(maid))) {
                throw new IllegalStateException("The " + path + " maid did not return from world storage: " + uuid);
            }
            boolean mounted = path.equals("mounted");
            boolean carriedByItem = path.equals("slab") || path.equals("photo");
            CfsResurrectionFixture.checkStorageRetry(server, uuid, carriedByItem);
            RegionProof region = ((AttachmentTarget) maid).getAttached(READ_PROOF);
            require(carriedByItem ? region == null : new RegionProof(previousWriter, path).equals(region),
                    "Unexpected world-only proof for " + path + ": " + region);
            if (mounted) {
                Entity vehicle = maid.getVehicle();
                require(vehicle != null && MINECART.equals(BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType()))
                                && vehicle.getUUID().equals(UUID.fromString(ids[5])),
                        "The passenger must return riding the original minecart");
            }
            report.append(path).append(": ").append(uuid)
                    .append(carriedByItem ? " carried only the generic marker through item, fresh spawn and world reload.\n"
                            : mounted ? " retained both markers in its original minecart passenger record.\n"
                            : " retained both markers on direct world reload.\n");
        }
        checkDestination(level, nether, owner, UUID.fromString(ids[6]), previousWriter, report);
        CfsResurrectionFixture.checkStorageRetry(server, UUID.fromString(ids[6]), false);
        report.append("Recovery committed for control, minecart and Nether. Same-UUID photo and slab stayed pending.\n");
        Signals.write("maid-storage-report", report.toString());
        return true;
    }

    private static TamableAnimal teleport(ServerLevel source, ServerLevel destination, ServerPlayer owner) {
        TamableAnimal original = spawn(source, owner, new BlockPos(5, 81, 5), TRANSFER);
        original.setNoGravity(true);
        Entity teleported = original.teleport(new TeleportTransition(destination,
                new Vec3(5.5, 140, 8.5), Vec3.ZERO, 0, 0, TeleportTransition.DO_NOTHING));
        if (!(teleported instanceof TamableAnimal moved) || !original.isRemoved() || moved == original
                || moved.level() != destination || destination.getEntity(moved.getUUID()) != moved
                || !original.getUUID().equals(moved.getUUID()) || !sameOwner(moved, owner)) {
            throw new IllegalStateException("The native dimension transfer did not replace the same owned maid");
        }
        // Fabric transfers both attachments across dimensions without involving item serialization.
        require(TRANSFER.equals(marker(moved)) && TRANSFER.equals(((AttachmentTarget) moved).getAttached(WRITE_PROOF))
                        && !((EntityLoadData) moved).isLoadedFromDisk(),
                "Expected both attachments on Fabric's new entity before saving the destination");
        return moved;
    }

    private static void checkDestination(ServerLevel source, ServerLevel destination, ServerPlayer owner, UUID uuid,
                                         UUID previousWriter, StringBuilder report) {
        if (!(destination.getEntity(uuid) instanceof TamableAnimal maid) || !maid.isAlive() || !sameOwner(maid, owner)
                || !((EntityLoadData) maid).isLoadedFromDisk() || !TRANSFER.equals(marker(maid)) || source.getEntity(uuid) != null) {
            throw new IllegalStateException("The transferred maid did not return only in its destination: " + uuid);
        }
        require(new RegionProof(previousWriter, TRANSFER).equals(((AttachmentTarget) maid).getAttached(READ_PROOF)),
                "The destination record did not retain the world-only marker");
        report.append(TRANSFER).append(": ").append(uuid)
                .append(" retained the world-only marker after Fabric's automatic handoff and Nether reload.\n");
    }

    private static boolean sameOwner(TamableAnimal maid, ServerPlayer player) {
        var owner = maid.getOwnerReference();
        return owner != null && owner.getUUID().equals(player.getUUID());
    }

    private static ServerLevel nether(MinecraftServer server) {
        var level = server.getLevel(Level.NETHER);
        require(level != null, "Missing Nether for the isolated dimension transfer");
        return level;
    }

    private static TamableAnimal spawn(ServerLevel level, ServerPlayer owner, BlockPos pos, String proof) {
        var type = BuiltInRegistries.ENTITY_TYPE.getValue(MAID);
        if (type == null || !(type.create(level, EntitySpawnReason.TRIGGERED) instanceof TamableAnimal maid)) {
            throw new IllegalStateException("Native maid type missing");
        }
        maid.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        maid.tame(owner);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        ((AttachmentTarget) maid).setAttached(MARKER, proof);
        ((AttachmentTarget) maid).setAttached(WRITE_PROOF, proof);
        CfsResurrectionFixture.stageStorageRetry(level, maid, owner);
        require(level.addFreshEntity(maid) && !((EntityLoadData) maid).isLoadedFromDisk(), "Expected a fresh maid spawn");
        return maid;
    }

    private static TamableAnimal release(ServerLevel level, ServerPlayer owner, TamableAnimal original,
                                          ItemStack item, BlockPos base, String proof) {
        for (var copy : List.of(item, item.copy())) {
            var tag = storedData(copy);
            require(proof.equals(tag.getCompoundOrEmpty(AttachmentTarget.NBT_ATTACHMENT_KEY).getStringOr(MARKER_ID.toString(), ""))
                            && !tag.contains(WORLD_KEY) && !tag.contains(RECOVERY_KEY),
                    "Expected the " + proof + " item to contain only the generic marker");
        }
        owner.setItemInHand(HAND, item);
        var hit = new BlockHitResult(Vec3.upFromBottomCenterOf(base, 1), Direction.UP, base, false);
        require(item.getItem().useOn(new UseOnContext(owner, HAND, hit)).consumesAction(), "Release did not consume action: " + proof);
        if (!(level.getEntity(original.getUUID()) instanceof TamableAnimal released) || released == original
                || !released.isAlive() || !released.isOwnedBy(owner)) {
            throw new IllegalStateException("Native " + proof + " release did not restore the maid UUID and owner");
        }
        require(proof.equals(marker(released)) && ((AttachmentTarget) released).getAttached(WRITE_PROOF) == null
                        && !((EntityLoadData) released).isLoadedFromDisk(),
                "Expected a fresh entity carrying the " + proof + " marker");
        return released;
    }

    private static String marker(TamableAnimal maid) {
        return ((AttachmentTarget) maid).getAttached(MARKER);
    }

    public static void markWorldRecord(Entity entity, CompoundTag tag) {
        if (entity instanceof TamableAnimal maid) {
            String proof = ((AttachmentTarget) maid).getAttached(WRITE_PROOF);
            if (proof != null) {
                var record = new CompoundTag();
                record.putString("writer", WRITER.toString());
                record.putString("marker", proof);
                tag.put(WORLD_KEY, record);
                WRITTEN_PROOFS.add(maid.getUUID());
            }
        }
        // A passenger appears inside its vehicle record, not as a separate top-level entity.
        var passengers = entity.getPassengers();
        if (!passengers.isEmpty()) {
            for (var child : tag.getListOrEmpty("Passengers")) {
                if (!(child instanceof CompoundTag passengerTag)) continue;
                UUID uuid = passengerTag.read("UUID", UUIDUtil.CODEC).orElse(null);
                for (Entity passenger : passengers) {
                    if (passenger.getUUID().equals(uuid)) {
                        markWorldRecord(passenger, passengerTag);
                        break;
                    }
                }
            }
        }
    }

    public static List<Entity> decodeWorldRecords(ServerLevel level, Stream<Entity> entities) {
        var previous = REGION_DECODE.get();
        REGION_DECODE.set(level);
        try {
            return entities.toList();
        } finally {
            if (previous == null) REGION_DECODE.remove();
            else REGION_DECODE.set(previous);
        }
    }

    public static void observeWorldEntity(Level level, ValueInput input, Entity entity) {
        if (REGION_DECODE.get() != level || !(entity instanceof TamableAnimal maid)
                || !MAID.equals(BuiltInRegistries.ENTITY_TYPE.getKey(maid.getType()))) return;
        var record = input.child(WORLD_KEY).orElse(null);
        if (record == null) return;
        String marker = record.getStringOr("marker", "");
        UUID writer;
        try {
            writer = UUID.fromString(record.getStringOr("writer", ""));
        } catch (IllegalArgumentException invalid) {
            return;
        }
        if (marker.isEmpty()) return;
        var target = (AttachmentTarget) maid;
        // Reading is not consumption: retain the marker for another save if left pending.
        target.setAttached(WRITE_PROOF, marker);
        if (!WRITER.equals(writer)) target.setAttached(READ_PROOF, new RegionProof(writer, marker));
    }

    private static CompoundTag storedData(ItemStack item) {
        try {
            var owner = Class.forName("com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent");
            var component = (DataComponentType<?>) owner.getField("MAID_INFO").get(null);
            if (!(item.get(component) instanceof CustomData data)) throw new IllegalStateException("Missing native maid item data");
            return data.copyTag();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not inspect Liequan's item data component", failure);
        }
    }

    private static ServerPlayer owner(MinecraftServer server) {
        var owner = server.getPlayerList().getPlayer("Publisher");
        require(owner != null && owner.level() == server.overworld(), "Missing staged maid owner");
        return owner;
    }

    private static ItemStack take(ServerPlayer owner, Identifier item) {
        for (int slot = 0; slot < owner.getInventory().getContainerSize(); slot++) {
            var stack = owner.getInventory().getItem(slot);
            if (item.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))) return owner.getInventory().removeItem(slot, 1);
        }
        throw new IllegalStateException("Missing captured item " + item);
    }

    private static String idOf(TamableAnimal maid) { return maid.getUUID().toString(); }
    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("touhou_little_maid", path); }
    private static ItemStack stack(String path) {
        var key = id(path);
        var item = BuiltInRegistries.ITEM.getValue(key);
        require(item != null && key.equals(BuiltInRegistries.ITEM.getKey(item)), "Missing native item " + key);
        return item.getDefaultInstance();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
