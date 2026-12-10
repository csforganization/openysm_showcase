package org.openysm.showcase.client.event;

import dev.architectury.event.events.client.ClientCommandRegistrationEvent;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import net.minecraft.commands.Commands;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.command.OpenYSMClientCommand;
import org.openysm.showcase.command.RootClientCommand;

public final class ClientCommandRegistry {

    private ClientCommandRegistry() {
    }

    public static void registerClient() {
        ClientCommandRegistrationEvent.EVENT.register((dispatcher, context) -> {
            if (OpenYsmShowcase.isAvailable()) {
                OpenYSMClientCommand.registerClientCommands(dispatcher);
            }
        });
        // Debug commands still use the integrated command dispatcher, even without our server mod installed.
        CommandRegistrationEvent.EVENT.register((dispatcher, registry, selection) -> {
            if (selection == Commands.CommandSelection.INTEGRATED && OpenYsmShowcase.isAvailable()) {
                RootClientCommand.registerIntegratedDebugCommands(dispatcher);
            }
        });
    }
}
