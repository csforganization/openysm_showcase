package org.openysm.showcase.network.message;

import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.event.EntityJoinCallbackEvent;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.internal.api.network.PacketContext;

public class S2CSetModelAndTexturePacket {

    private final int entityId;

    private final String modelId;

    private final String textureId;

    private final boolean disabled;

    private final S2CSyncPlayerStatePacket entityModelSync;

    public S2CSetModelAndTexturePacket(int entityId, String modelId, String textureId, boolean disabled, S2CSyncPlayerStatePacket playerState) {
        this.entityId = entityId;
        this.modelId = modelId;
        this.textureId = textureId;
        this.entityModelSync = playerState;
        this.disabled = disabled;
    }

    public static void encode(S2CSetModelAndTexturePacket other, FriendlyByteBuf friendlyByteBuf) {
        friendlyByteBuf.writeVarInt(other.entityId);
        friendlyByteBuf.writeUtf(other.modelId);
        friendlyByteBuf.writeUtf(other.textureId);
        friendlyByteBuf.writeBoolean(other.disabled);
        S2CSyncPlayerStatePacket.encode(other.entityModelSync, friendlyByteBuf);
    }

    public static S2CSetModelAndTexturePacket decode(FriendlyByteBuf friendlyByteBuf) {
        return new S2CSetModelAndTexturePacket(friendlyByteBuf.readVarInt(), friendlyByteBuf.readUtf(), friendlyByteBuf.readUtf(), friendlyByteBuf.readBoolean(), S2CSyncPlayerStatePacket.decode(friendlyByteBuf));
    }

    public static void handle(S2CSetModelAndTexturePacket other, PacketContext ctx) {
        if (ctx.isClientSide()) {
            EntityJoinCallbackEvent.addCallback(other.entityId, entity -> applyOnClient(entity, other));
        }
    }

    @Environment(EnvType.CLIENT)
    public static void applyOnClient(Entity entity, S2CSetModelAndTexturePacket other) {
        boolean keepLocalModel = entity == Minecraft.getInstance().player
                ? ClientOnlyMode.isForced() || ShowcaseClient.isLocalOverride() || ShowcaseClient.isLocalVanilla()
                : ShowcaseClient.appearance(entity.getUUID()) != null;
        PlayerCapability.get(entity).ifPresent(cap -> {
            if (!keepLocalModel) {
                if (ClientModelCatalog.isDirectoryKey(other.modelId)) {
                    cap.initModelWithTexture(other.modelId, other.textureId);
                }
                cap.setForceDisabled(other.disabled);
            }
            S2CSyncPlayerStatePacket.handleCapability(entity, other.entityModelSync);
        });
    }
}