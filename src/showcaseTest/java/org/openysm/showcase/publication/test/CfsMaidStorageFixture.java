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
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** Test-only marker: compare ordinary world reload with native Tsumugi item storage. */
final class CfsMaidStorageFixture {
    private static final Identifier MARKER_ID = Identifier.parse("openysm_showcase_test:maid_storage_probe");
    private static final AttachmentType<String> MARKER = AttachmentRegistry.createPersistent(MARKER_ID, Codec.STRING);
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private static final Identifier MAID = id("maid");

    private CfsMaidStorageFixture() {}

    static void register() {
        var version = FabricLoader.getInstance().getModContainer("touhou_little_maid").orElseThrow()
                .getMetadata().getVersion().getFriendlyString();
        require(version.equals("1.0.24+mc26.2"), "Storage fixture requires Tsumugi 1.0.24+mc26.2");
    }

    static void prepare(MinecraftServer server) {
        var level = server.overworld();
        var owner = owner(server);

        // Take the photo first so the native camera ray can only hit the intended maid.
        var photo = spawn(level, owner, new BlockPos(8, 81, 9), "photo");
        var camera = stack("camera");
        owner.setItemInHand(HAND, camera);
        owner.lookAt(EntityAnchorArgument.Anchor.EYES, photo.getBoundingBox().getCenter());
        camera.getItem().use(level, owner, HAND);
        require(photo.isRemoved(), "The native camera did not capture its target");
        var photoItem = take(owner, id("photo"));
        var fromPhoto = release(level, owner, photo, photoItem, new BlockPos(6, 80, 11), "photo");

        var slab = spawn(level, owner, new BlockPos(10, 81, 9), "slab");
        owner.setItemInHand(HAND, stack("smart_slab_empty"));
        slab.interact(owner, HAND, Vec3.ZERO);
        require(slab.isRemoved() && BuiltInRegistries.ITEM.getKey(owner.getItemInHand(HAND).getItem())
                .equals(id("smart_slab_has_maid")), "The native empty slab did not capture its target");
        var fromSlab = release(level, owner, slab, owner.getItemInHand(HAND), new BlockPos(10, 80, 11), "slab");

        var control = spawn(level, owner, new BlockPos(13, 81, 11), "control");
        Signals.write("maid-storage-prepared", idOf(control) + " " + idOf(fromSlab) + " " + idOf(fromPhoto));
    }

    static boolean checkReload(MinecraftServer server, String[] ids) {
        var level = server.overworld();
        // All three are deliberately placed in this one chunk, loaded by the fixture players.
        if (!level.areEntitiesLoaded(ChunkPos.ZERO.pack())) return false;
        var owner = owner(server);
        var report = new StringBuilder("CFS Tsumugi 1.0.24+mc26.2; normal stop and world reload.\n");
        var paths = List.of("control", "slab", "photo");
        for (int i = 0; i < paths.size(); i++) {
            var uuid = UUID.fromString(ids[i + 1]);
            var path = paths.get(i);
            require(level.getEntity(uuid) instanceof TamableAnimal maid && maid.isAlive() && maid.isOwnedBy(owner)
                            && ((EntityLoadData) maid).isLoadedFromDisk() && path.equals(marker(maid)),
                    "The " + path + " maid did not return from world storage with its marker: " + uuid);
            report.append(path).append(": ").append(uuid)
                    .append(i == 0 ? " kept marker on direct world reload.\n"
                            : " carried marker through item, fresh spawn and world reload.\n");
        }
        Signals.write("maid-storage-report", report.toString());
        return true;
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
        require(level.addFreshEntity(maid) && !((EntityLoadData) maid).isLoadedFromDisk(), "Expected a fresh maid spawn");
        return maid;
    }

    private static TamableAnimal release(ServerLevel level, ServerPlayer owner, TamableAnimal original,
                                          ItemStack item, BlockPos base, String proof) {
        require(proof.equals(storedMarker(item)) && proof.equals(storedMarker(item.copy())),
                "Expected the " + proof + " item and its copy to contain the test marker");
        owner.setItemInHand(HAND, item);
        var hit = new BlockHitResult(Vec3.upFromBottomCenterOf(base, 1), Direction.UP, base, false);
        require(item.getItem().useOn(new UseOnContext(owner, HAND, hit)).consumesAction(), "Release did not consume action: " + proof);
        if (!(level.getEntity(original.getUUID()) instanceof TamableAnimal released) || released == original
                || !released.isAlive() || !released.isOwnedBy(owner)) {
            throw new IllegalStateException("Native " + proof + " release did not restore the maid UUID and owner");
        }
        require(proof.equals(marker(released)) && !((EntityLoadData) released).isLoadedFromDisk(),
                "Expected a fresh entity carrying the " + proof + " marker");
        return released;
    }

    private static String marker(TamableAnimal maid) {
        return ((AttachmentTarget) maid).getAttached(MARKER);
    }

    private static String storedMarker(ItemStack item) {
        try {
            var owner = Class.forName("com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent");
            var component = (DataComponentType<?>) owner.getField("MAID_INFO").get(null);
            if (!(item.get(component) instanceof CustomData data)) return "";
            return data.copyTag().getCompoundOrEmpty(AttachmentTarget.NBT_ATTACHMENT_KEY).getStringOr(MARKER_ID.toString(), "");
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not inspect Tsumugi's item data component", failure);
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
