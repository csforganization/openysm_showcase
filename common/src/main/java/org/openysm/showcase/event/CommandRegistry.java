package org.openysm.showcase.event;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.synchronization.SuggestionProviders;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.command.RootCommand;
import org.openysm.showcase.model.ServerModelManager;

import java.util.ArrayList;

public final class CommandRegistry {

    private CommandRegistry() {
    }

    public static final SuggestionProvider<CommandSourceStack> MODEL_IDS = registerServerSuggestion("models", (context, builder) ->
            SharedSuggestionProvider.suggest(ServerModelManager.getServerModelInfo().keySet().stream()
                    .map(StringArgumentType::escapeIfRequired).toList(), builder));

    // Keep the wire ID and dedicated-server behavior; there is no server-side equivalent of the client's default model.
    public static final SuggestionProvider<CommandSourceStack> ANIMATION_NAMES = registerServerSuggestion("animations", (context, builder) ->
            Suggestions.empty());

    public static final SuggestionProvider<CommandSourceStack> TEXTURE_IDS = registerServerSuggestion("textures", (context, builder) -> {
        String modelId = context.getArgument("model_id", String.class);
        var model = ServerModelManager.getServerModelInfo().get(ServerModelManager.resolveLegacyDirectoryId(modelId));
        if (model == null) {
            return Suggestions.empty();
        }
        var textures = new ArrayList<String>();
        textures.add("-");
        model.getModelInfo().getTextures().stream().map(StringArgumentType::escapeIfRequired).forEach(textures::add);
        return SharedSuggestionProvider.suggest(textures, builder);
    });

    private static SuggestionProvider<CommandSourceStack> registerServerSuggestion(String id, SuggestionProvider<SharedSuggestionProvider> provider) {
        return SuggestionProviders.register(Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, id), (context, builder) -> {
            // Client-only installations use vanilla ASK_SERVER for unknown IDs. Co-installed clients know the IDs,
            // but must still ask the connected server instead of looking at this JVM's catalog.
            if (!(context.getSource() instanceof CommandSourceStack)) {
                return context.getSource().customSuggestion(context);
            }
            return provider.getSuggestions(context, builder);
        });
    }

    public static void registerServer() {
        CommandRegistrationEvent.EVENT.register((dispatcher, registry, selection) -> {
            if (OpenYsmShowcase.isAvailable()) {
                RootCommand.registerCommands(dispatcher);
            } else {
                RootCommand.registerFallbackCommands(dispatcher);
            }
        });
    }
}
