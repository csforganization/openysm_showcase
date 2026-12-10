package org.openysm.showcase.command.subcommands;

import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.publication.server.ShowcaseServer;
import org.openysm.showcase.event.CommandRegistry;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.util.YSMMessageFormatter;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.time.StopWatch;

import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public class ModelCommand {

    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().excludeFieldsWithoutExposeAnnotation().create();

    private static final String MODEL_NAME = "model";

    private static final String LITERAL_RELOAD = "reload";

    private static final String SET_NAME = "set";

    private static final String DISABLE_NAME = "disable";

    private static final String TARGETS_NAME = "targets";

    private static final String MODEL_ID_NAME = "model_id";

    private static final String TEXTURE_ID_NAME = "texture_id";

    private static final String PLAYERS_NAME = "players";

    private static final String ARG_VALUE = "value";

    public static LiteralArgumentBuilder<CommandSourceStack> register() {
        LiteralArgumentBuilder<CommandSourceStack> model = Commands.literal(MODEL_NAME).requires(commandSourceStack -> YSMMessageFormatter.hasCommandPermission(commandSourceStack, 2));
        model.then(Commands.literal(LITERAL_RELOAD).executes(ModelCommand::reloadAllPack));
        model.then(Commands.literal(DISABLE_NAME).then(Commands.argument(PLAYERS_NAME, EntityArgument.players()).then(Commands.argument(ARG_VALUE, BoolArgumentType.bool()).executes(ModelCommand::disableModel))));
        LiteralArgumentBuilder<CommandSourceStack> set = Commands.literal(SET_NAME);
        RequiredArgumentBuilder<CommandSourceStack, EntitySelector> targets = Commands.argument(TARGETS_NAME, EntityArgument.players());
        RequiredArgumentBuilder<CommandSourceStack, String> modelId = Commands.argument(MODEL_ID_NAME, StringArgumentType.string()).suggests(CommandRegistry.MODEL_IDS);
        RequiredArgumentBuilder<CommandSourceStack, String> textureId = Commands.argument(TEXTURE_ID_NAME, StringArgumentType.string()).suggests(CommandRegistry.TEXTURE_IDS);
        model.then(set.then(targets.then(modelId.then(textureId.executes(ModelCommand::setModel)))));
        model.then(Commands.literal("clear").then(Commands.argument(TARGETS_NAME, EntityArgument.players())
                .executes(ModelCommand::clearForcedModel)));
        return model;
    }

    private static int setModel(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Collection<ServerPlayer> targets = EntityArgument.getPlayers(context, TARGETS_NAME);
        String modelName = ServerModelManager.resolveLegacyDirectoryId(StringArgumentType.getString(context, MODEL_ID_NAME));
        String textureName = StringArgumentType.getString(context, TEXTURE_ID_NAME);
        ServerModelData info = ServerModelManager.getServerModelInfo().get(modelName);
        if (info == null) {
            context.getSource().sendSuccess(() -> Component.translatable("commands.openysm_showcase.export.not_exist", modelName), true);
            return Command.SINGLE_SUCCESS;
        }
        var textures = info.getModelInfo().getTextures();
        if (textures.isEmpty()) {
            context.getSource().sendFailure(Component.literal("This model has no selectable textures."));
            return 0;
        }
        if (Objects.equals(textureName, "-")) {
            textureName = info.getLoadedModelData().getModelProperties().getDefaultTexture();
            if (StringUtils.isBlank(textureName) || !textures.contains(textureName)) textureName = textures.get(0);
        } else if (!textures.contains(textureName)) {
            context.getSource().sendFailure(Component.literal("Unknown texture for this model: " + textureName));
            return 0;
        }
        String finalTextureName = textureName;
        targets.forEach(player -> ModelInfoCapability.get(player).ifPresent(cap -> {
            cap.setModelAndTexture(modelName, finalTextureName);
            cap.setMandatory(true);
            ShowcaseServer.legacyOverrideChanged(player);
            context.getSource().sendSuccess(() -> Component.translatable("message.openysm_showcase.model.set.success", modelName, player.getScoreboardName()), true);
        }));
        return Command.SINGLE_SUCCESS;
    }

    private static int clearForcedModel(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var targets = EntityArgument.getPlayers(context, TARGETS_NAME);
        for (ServerPlayer player : targets) {
            ModelInfoCapability.get(player).ifPresent(cap -> {
                if (!cap.isMandatory()) return;
                cap.setMandatory(false);
                cap.resetToDefault();
                ShowcaseServer.legacyOverrideChanged(player);
            });
        }
        context.getSource().sendSuccess(() -> Component.literal("Cleared forced model selection for " + targets.size() + " player(s)."), true);
        return targets.size();
    }

    private static int reloadAllPack(CommandContext<CommandSourceStack> context) {
        context.getSource().sendSuccess(() -> Component.translatable("message.openysm_showcase.model.reload.start"), true);
        StopWatch watch = StopWatch.createStarted();
        if (!ServerModelManager.loadModels(result -> {
            if (result.getErrorMessage() != null) {
                YSMMessageFormatter.sendServerMessage(context.getSource(), YSMMessageFormatter.withPrefix(result.getErrorMessage()), true);
            }
            if (result.isSuccess()) {
                YSMMessageFormatter.sendServerMessage(context.getSource(), Component.translatable("message.openysm_showcase.model.reload.complete", Double.valueOf(watch.getTime(TimeUnit.MICROSECONDS) / 1000.0d)), true);
            }
        })) {
            context.getSource().sendFailure(Component.translatable("message.openysm_showcase.model.reload.in_progress"));
            return Command.SINGLE_SUCCESS;
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int disableModel(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        String str;
        Collection<ServerPlayer> targets = EntityArgument.getPlayers(context, PLAYERS_NAME);
        boolean bool = BoolArgumentType.getBool(context, ARG_VALUE);
        if (bool) {
            str = "message.openysm_showcase.model.disable.true";
        } else {
            str = "message.openysm_showcase.model.disable.false";
        }
        String str2 = str;
        targets.forEach(player -> ModelInfoCapability.get(player).ifPresent(cap -> {
            cap.setDisabled(bool);
            ShowcaseServer.legacyOverrideChanged(player);
            context.getSource().sendSuccess(() -> Component.translatable(str2, player.getScoreboardName()), true);
        }));
        return Command.SINGLE_SUCCESS;
    }
}