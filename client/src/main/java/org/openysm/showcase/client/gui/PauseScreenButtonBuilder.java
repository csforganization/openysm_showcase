package org.openysm.showcase.client.gui;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.config.GeneralConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public class PauseScreenButtonBuilder {
    public static boolean isAndroid() {
        return OpenYsmShowcase.isOnAndroid();
    }

    @Nullable
    public static List<Button> createButtons(PauseScreen pauseScreen) {
        if (isAndroid()) {
            Minecraft minecraft = Minecraft.getInstance();
            Button buttonBuild = Button.builder(Component.translatable("gui.openysm_showcase.skin"), button -> {
                if (GeneralConfig.DISCLAIMER_SHOW.get()) {
                    minecraft.gui.setScreen(new DisclaimerScreen());
                } else {
                    minecraft.gui.setScreen(new PlayerModelScreen());
                }
            }).bounds((pauseScreen.width / 2) - 69, pauseScreen.height - 35, 138, 30).build();
            buttonBuild.setTooltip(Tooltip.create(Component.translatable("key.openysm_showcase.player_model.desc")));
            Button buttonBuild2 = Button.builder(Component.literal("🔧"), button2 -> {
                minecraft.gui.setScreen(new ExtraPlayerRenderScreen());
            }).bounds((pauseScreen.width / 2) - 120, pauseScreen.height - 35, 50, 30).build();
            buttonBuild2.setTooltip(Tooltip.create(Component.translatable("key.openysm_showcase.open_extra_player_render.desc")));
            Button buttonBuild3 = Button.builder(Component.literal("😄"), button3 -> {
                if (minecraft.player != null) {
                    PlayerCapability.get(minecraft.player).ifPresent(cap -> {
                        String str = cap.getModelId();
                        ModelAssembly modelAssembly = cap.getModelAssembly();
                        if (modelAssembly != null && !modelAssembly.getModelData().getModelProperties().getExtraAnimation().isEmpty()) {
                            minecraft.gui.setScreen(new AnimationRouletteScreen(str, modelAssembly, cap));
                        }
                    });
                }
            }).bounds((pauseScreen.width / 2) + 69, pauseScreen.height - 35, 50, 30).build();
            buttonBuild3.setTooltip(Tooltip.create(Component.translatable("key.openysm_showcase.animation_roulette.desc")));
            return List.of(buttonBuild, buttonBuild2, buttonBuild3);
        }
        return null;
    }
}