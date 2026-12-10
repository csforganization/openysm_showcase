package org.openysm.showcase;

import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import org.openysm.showcase.network.message.S2CModelSyncPayload;
import org.openysm.showcase.util.ItemTagsConstants;
import java.nio.ByteBuffer;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class OpenYsmGameTest {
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
            if (!NetworkHandler.CHANNEL_ID.toString().equals("openysm_showcase:directory_v2")) helper.fail("Wrong directory channel identity");
            if (!NetworkHandler.VERSION.equals("2")) helper.fail("Wrong directory protocol version");
            if (!NetworkHandler.negotiateChannel(negotiated, "2")) helper.fail("Protocol negotiation failed");
            if (!NetworkHandler.supportsModelSyncFragments(negotiated)) helper.fail("Required fragment support was not recorded");
            if (NetworkHandler.supportsModelSyncFragments(unnegotiated)) helper.fail("New connection inherited negotiation");
            for (String invalid : new String[]{"", "2.6.0", "1", "not-the-protocol"}) {
                if (NetworkHandler.negotiateChannel(unnegotiated, invalid)) helper.fail("Accepted version: " + invalid);
            }
            if (NetworkHandler.supportsModelSyncFragments(unnegotiated)) helper.fail("A rejected version enabled directory sync");
            if (NetworkHandler.negotiateChannel(negotiated, "2")) helper.fail("Duplicate handshake accepted");
            var large = new S2CModelSyncPayload(ByteBuffer.allocate(31_500));
            if (NetworkHandler.toClientboundPackets(large).size() != 2) helper.fail("Large directory packet was not split");
            if (!NetworkHandler.negotiateChannel(unnegotiated, "2")) helper.fail("Rejection poisoned later negotiation");
            helper.succeed();
        } finally {
            negotiatedChannel.finishAndReleaseAll();
            unnegotiatedChannel.finishAndReleaseAll();
        }
    }
}
