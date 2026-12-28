package org.openysm.showcase.command;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.command.subcommands.*;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public class RootCommand {

    private static final String ROOT_NAME = OpenYsmShowcase.MOD_ID;

    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(ROOT_NAME)
                .requires(source -> ServerModelManager.isHosting());
        root.then(ModelCommand.register());
        root.then(ExportCommand.register());
        root.then(PlayAnimationCommand.register());
        root.then(MoLangCommand.register());
        root.then(PingCommand.register());
        dispatcher.register(root);
    }
}
