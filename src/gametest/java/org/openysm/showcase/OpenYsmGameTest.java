package org.openysm.showcase;

import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.capability.ProjectileModelCapability;
import org.openysm.showcase.capability.VehicleModelCapability;
import org.openysm.showcase.capability.fabric.ModelInfoComponent;
import org.openysm.showcase.capability.fabric.ProjectileModelComponent;
import org.openysm.showcase.capability.fabric.VehicleModelComponent;
import org.openysm.showcase.event.CapabilityEvent;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.network.message.FeedbackData;
import it.unimi.dsi.fastutil.objects.Object2FloatArrayMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.openysm.showcase.internal.api.network.PacketContext;
import org.openysm.showcase.internal.api.network.fabric.YSMChannelImpl;
import org.openysm.showcase.internal.api.network.fabric.YSMPayload;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import org.openysm.showcase.network.message.S2CModelSyncPayload;
import org.openysm.showcase.util.ItemTagsConstants;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Consumer;

public final class OpenYsmGameTest {
    @GameTest
    public void reloadDiscardsOnlyObsoleteDirectoryFragments(GameTestHelper helper) {
        Connection connection = new Connection(PacketFlow.CLIENTBOUND);
        var channel = new EmbeddedChannel(connection);
        try {
            if (!NetworkHandler.negotiateChannel(connection, "3")) helper.fail("Directory handshake failed");
            PacketContext context = new PacketContext() {
                @Override public boolean isClientSide() { return true; }
                @Override public ServerPlayer getSender() { return null; }
                @Override public Connection getConnection() { return connection; }
                @Override public void enqueueWork(Runnable task) { task.run(); }
            };
            var delivered = new ArrayList<S2CModelSyncPayload>();
            Consumer<Packet<?>> receive = packet -> {
                var payload = (YSMPayload) ((ClientboundCustomPayloadPacket) packet).payload();
                YSMChannelImpl.dispatch(payload, context, (message, ctx) -> delivered.add((S2CModelSyncPayload) message));
            };
            Packet<?> obsolete = null;
            for (int i = 1; i <= 12; i++) {
                receive.accept(offer(i));
                var parts = NetworkHandler.toClientboundPackets(new S2CModelSyncPayload(i, false, new byte[60_001]));
                receive.accept(parts.getFirst());
                obsolete = parts.get(1);
            }
            if (delivered.size() != 12 || delivered.stream().anyMatch(message -> !message.offer())) {
                helper.fail("An interrupted listing was applied");
            }
            int exchange = 12;
            for (int length : new int[]{29_990, 29_991, 30_000, 30_001, S2CModelSyncPayload.MAX_LISTING}) {
                delivered.clear();
                byte[] data = new byte[length];
                new java.util.Random(length).nextBytes(data);
                var message = new S2CModelSyncPayload(++exchange, false, data);
                var parts = NetworkHandler.toClientboundPackets(message);
                receive.accept(parts.getFirst()); // Unsolicited data must not reserve space.
                receive.accept(offer(exchange));
                if (parts.size() > 1) receive.accept(parts.getLast()); // Out of order.
                receive.accept(parts.getFirst());
                receive.accept(obsolete);
                receive.accept(offer(exchange - 1));
                receive.accept(offer(exchange));
                for (var part : parts) receive.accept(part); // Including a duplicate first fragment.
                receive.accept(parts.getLast());
                if (delivered.size() != 2 || !delivered.getFirst().offer() || delivered.getLast().offer()
                        || delivered.getLast().exchange() != exchange || !Arrays.equals(data, delivered.getLast().data())) {
                    helper.fail("Directory listing did not arrive exactly once at length " + length);
                }
            }
            helper.succeed();
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    private static Packet<?> offer(long exchange) {
        return NetworkHandler.toClientboundPackets(new S2CModelSyncPayload(exchange, true, new byte[128])).getFirst();
    }

    @GameTest(maxTicks = 200)
    public void dedicatedServerLoadsCatalogAndPlayerComponent(GameTestHelper helper) {
        helper.succeedWhen(() -> {
            if (NativeLibLoader.isLoaded()) helper.fail("A dedicated server loaded the rendering library");
            if (ServerModelManager.getCurrentServer() != helper.getLevel().getServer()) helper.fail("Server lifecycle not attached");
            if (!ServerModelManager.getServerModelInfo().containsKey(org.openysm.showcase.model.BundledModels.key("misc/1_alex"))) {
                helper.fail("Packaged Alex model not in server catalog");
            }
            if (ModelInfoCapability.get(helper.makeMockServerPlayerInLevel()).isEmpty()) helper.fail("Player has no model component");
        });
    }

    @GameTest
    public void projectileModelBelongsToTheOwnerAtLaunch(GameTestHelper helper) {
        var owner = helper.makeMockServerPlayerInLevel();
        var info = ModelInfoCapability.get(owner).orElseThrow();
        info.setMandatory(true);
        info.setModelAndTexture("default", "default");
        var first = helper.spawn(EntityTypes.SNOWBALL, 0, 1, 0);
        first.setOwner(owner);
        var original = ProjectileModelCapability.get(first).orElseThrow();
        if (first.getOwner() != owner || original.isInitialized()) helper.fail("Expected default projectile");

        String model = BundledModels.key("misc/1_alex");
        info.setModelAndTexture(model, ServerModelManager.getShowcaseDirectoryTexture(model, "", true));
        info.createSyncMessage(owner, true).orElseThrow();
        if (original.isInitialized()) helper.fail("A later player model switch retroactively changed a projectile");
        var next = helper.spawn(EntityTypes.SNOWBALL, 0, 1, 0);
        next.setOwner(owner);
        var active = ProjectileModelCapability.get(next).orElseThrow();
        if (!active.isInitialized() || !model.equals(active.getOwnerModelId())) helper.fail("Missing launch model");
        next.setOwner((Entity) null);
        if (active.isInitialized() || !active.getMolangVars().isEmpty()) helper.fail("Detached projectile retained its model");
        helper.succeed();
    }

    @GameTest
    public void vehicleResetsWhenTheRiderReturnsToDefault(GameTestHelper helper) {
        var owner = helper.makeMockServerPlayerInLevel();
        var info = ModelInfoCapability.get(owner).orElseThrow();
        info.setMandatory(true);
        var vehicle = helper.spawn(EntityTypes.MINECART, 0, 1, 0);
        String model = BundledModels.key("misc/1_alex");
        info.setModelAndTexture(model, ServerModelManager.getShowcaseDirectoryTexture(model, "", true));
        info.getMolangVars().orElseThrow().put("v.test", 7f);
        CapabilityEvent.syncVehicleModel(vehicle, owner);
        var active = VehicleModelCapability.get(vehicle).orElseThrow();
        if (!active.isInitialized() || !model.equals(active.getOwnerModelId())
                || active.getMolangVars().getFloat("v.test") != 7f) helper.fail("Missing vehicle state");
        info.setModelAndTexture("default", "default");
        CapabilityEvent.syncVehicleModel(vehicle, owner);
        if (active.isInitialized() || !active.getMolangVars().isEmpty()) helper.fail("Stale vehicle model after rider reset");
        info.setModelAndTexture(model, ServerModelManager.getShowcaseDirectoryTexture(model, "", true));
        if (info.getMolangVars().orElseThrow().getFloat("v.test") != 7f) helper.fail("Reset erased rider variables");
        helper.succeed();
    }

    @GameTest
    public void onlyActiveVehicleStateIsSaved(GameTestHelper helper) {
        var lookup = helper.getLevel().registryAccess();
        var reporter = ProblemReporter.DISCARDING;
        var component = new VehicleModelComponent();
        var empty = TagValueOutput.createWithContext(reporter, lookup);
        component.writeData(empty);
        if (empty.buildResult().contains("VehicleModel")) helper.fail("Unused entity wrote an empty vehicle model");
        var variables = new Object2FloatOpenHashMap<String>();
        variables.put("v.test", 3f);
        component.capability().setModel("cart", variables);
        var output = TagValueOutput.createWithContext(reporter, lookup);
        component.writeData(output);
        var restored = new VehicleModelComponent();
        restored.readData(TagValueInput.create(reporter, lookup, output.buildResult()));
        var value = restored.capability();
        if (!value.isInitialized() || !"cart".equals(value.getOwnerModelId()) || value.getMolangVars().getFloat("v.test") != 3f) {
            helper.fail("Vehicle attachment lost on save and restore");
        }
        restored.readData(TagValueInput.create(reporter, lookup, empty.buildResult()));
        if (restored.hasModel()) helper.fail("Empty input kept a stale vehicle model");
        var projectile = new ProjectileModelComponent();
        projectile.capability().setModel("arrow", variables);
        var arrow = TagValueOutput.createWithContext(reporter, lookup);
        projectile.writeData(arrow);
        projectile.readData(TagValueInput.create(reporter, lookup, arrow.buildResult()));
        if (!projectile.capability().isInitialized() || !"arrow".equals(projectile.capability().getOwnerModelId())
                || projectile.capability().getMolangVars().getFloat("v.test") != 3f) helper.fail("Projectile state lost on load");
        projectile.readData(TagValueInput.create(reporter, lookup, empty.buildResult()));
        var cleared = TagValueOutput.createWithContext(reporter, lookup);
        projectile.writeData(cleared);
        if (projectile.capability().isInitialized() || cleared.buildResult().contains("ProjectileModel")
                || variables.getFloat("v.test") != 3f) helper.fail("Empty projectile state changed the owner's variables");
        helper.succeed();
    }

    @GameTest
    public void directoryFeedbackDistinguishesFirstZeroFromDuplicates(GameTestHelper helper) {
        var player = helper.makeMockServerPlayerInLevel();
        var info = ModelInfoCapability.get(player).orElseThrow();
        String id = BundledModels.key("misc/1_alex");
        info.setModelAndTexture(id, ServerModelManager.getShowcaseDirectoryTexture(id, "", true));
        int hash = ServerModelManager.getModelDefinition(id).orElseThrow().getLoadedModelData().getHashId();
        var values = new Object2FloatArrayMap<String>();
        var feedback = new FeedbackData(hash, values, player.getId());
        values.put("zero", 0f);
        if (!info.applyFeedback(player, feedback) || info.applyFeedback(player, feedback)) {
            helper.fail("First zero must be stored exactly once");
        }
        for (int i = 1; i < FeedbackData.MAX_VALUES; i++) values.put("value" + i, (float) i);
        if (!info.applyFeedback(player, feedback) || info.applyFeedback(player, feedback)) helper.fail("Duplicate batch accepted");
        values.clear();
        values.put("zero", 1f);
        values.put("overflow", 2f);
        if (!info.applyFeedback(player, feedback)) helper.fail("Existing key could not change at capacity");
        var stored = info.getMolangVars().orElseThrow();
        if (stored.size() != FeedbackData.MAX_VALUES || stored.containsKey("overflow")
                || stored.getFloat("zero") != 1f) helper.fail("Incorrect directory variable limit");
        helper.succeed();
    }

    @GameTest
    public void damagedPlayerVariablesDoNotBlockLogin(GameTestHelper helper) {
        var lookup = helper.getLevel().registryAccess();
        var reporter = ProblemReporter.DISCARDING;
        var player = new ModelInfoComponent();
        var settings = new CompoundTag();
        settings.putBoolean("mandatory", true);
        settings.putBoolean("disabled", true);
        var groups = new CompoundTag();
        var variables = new CompoundTag();
        variables.putFloat("v.test", 1.0f);
        variables.putFloat("v.bad", Float.NaN);
        variables.putString("v.text", "bad");
        variables.putFloat("v".repeat(FeedbackData.MAX_KEY_LENGTH + 1), 2f);
        groups.put("bad-group", variables);
        groups.put("123", variables);
        settings.put("molang_storage", groups);
        var record = new CompoundTag();
        record.put("ModelInfo", settings);
        player.readData(TagValueInput.create(reporter, lookup, record));
        var out = TagValueOutput.createWithContext(reporter, lookup);
        player.writeData(out);
        var current = TagValueInput.create(reporter, lookup, out.buildResult());
        var restored = new ModelInfoComponent();
        restored.readData(current);
        var saved = restored.capability().serializeNBT().getCompound("molang_storage").orElseThrow();
        var values = saved.getCompound("123").orElseThrow();
        if (!restored.capability().isMandatory() || !restored.capability().isDisabled()
                || saved.contains("bad-group") || values.size() != 1 || values.getFloat("v.test").orElseThrow() != 1f) {
            helper.fail("Current component data changed on save or failed to isolate malformed values");
        }
        helper.succeed();
    }

    @GameTest
    public void loadsItemTagsForModelAnimations(GameTestHelper helper) {
        if (!new ItemStack(Items.DIAMOND_SWORD).is(ItemTagsConstants.SWORDS)) {
            helper.fail("The diamond sword must match sword-specific model animations");
        }
        if (!new ItemStack(Items.DIAMOND_PICKAXE).is(ItemTagsConstants.PICKAXES)) {
            helper.fail("The pickaxe must match pickaxe-specific model animations");
        }
        if (new ItemStack(Items.STICK).is(ItemTagsConstants.SWORDS)) {
            helper.fail("An ordinary stick must not match sword animations");
        }
        helper.succeed();
    }

    @GameTest
    public void handshakeIsPerConnection(GameTestHelper helper) {
        Connection negotiated = new Connection(PacketFlow.SERVERBOUND);
        Connection unnegotiated = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel negotiatedChannel = new EmbeddedChannel(negotiated);
        EmbeddedChannel unnegotiatedChannel = new EmbeddedChannel(unnegotiated);
        try {
            if (!NetworkHandler.CHANNEL_ID.toString().equals("openysm_showcase:directory_v3")) helper.fail("Wrong directory channel identity");
            if (!NetworkHandler.VERSION.equals("3")) helper.fail("Wrong directory protocol version");
            if (!NetworkHandler.negotiateChannel(negotiated, "3")) helper.fail("Protocol negotiation failed");
            if (!NetworkHandler.supportsModelSyncFragments(negotiated)) helper.fail("Required fragment support was not recorded");
            if (NetworkHandler.supportsModelSyncFragments(unnegotiated)) helper.fail("New connection inherited negotiation");
            for (String invalid : new String[]{"", "2.6.0", "1", "2", "not-the-protocol"}) {
                if (NetworkHandler.negotiateChannel(unnegotiated, invalid)) helper.fail("Accepted version: " + invalid);
            }
            if (NetworkHandler.supportsModelSyncFragments(unnegotiated)) helper.fail("A rejected version enabled directory sync");
            if (NetworkHandler.negotiateChannel(negotiated, "3")) helper.fail("Duplicate handshake accepted");
            var large = new S2CModelSyncPayload(1, false, new byte[31_500]);
            if (NetworkHandler.toClientboundPackets(large).size() != 2) helper.fail("Large directory packet was not split");
            if (!NetworkHandler.negotiateChannel(unnegotiated, "3")) helper.fail("Rejection poisoned later negotiation");
            helper.succeed();
        } finally {
            negotiatedChannel.finishAndReleaseAll();
            unnegotiatedChannel.finishAndReleaseAll();
        }
    }
}
