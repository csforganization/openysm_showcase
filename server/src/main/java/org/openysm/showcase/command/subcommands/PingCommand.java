package org.openysm.showcase.command.subcommands;

import org.openysm.showcase.fabric.ShowcaseFabricIds;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.S2CVersionCheckPacket;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public class PingCommand {

    private static final String PING_NAME = "ping";

    public static LiteralArgumentBuilder<CommandSourceStack> register() {
        return Commands.literal(PING_NAME).executes(PingCommand::executePing);
    }

    private static int executePing(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer playerOrException = context.getSource().getPlayerOrException();
        playerOrException.sendSystemMessage(Component.translatable("message.openysm_showcase.client.ping_result", ShowcaseFabricIds.container(ShowcaseFabricIds.SERVER).getMetadata().getVersion().getFriendlyString()));
        if (!NetworkHandler.isPlayerConnected(playerOrException)) {
            NetworkHandler.sendToClientPlayer(new S2CVersionCheckPacket(), playerOrException);
            return Command.SINGLE_SUCCESS;
        }
        return Command.SINGLE_SUCCESS;
    }
}