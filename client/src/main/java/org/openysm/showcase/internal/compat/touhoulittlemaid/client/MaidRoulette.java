package org.openysm.showcase.internal.compat.touhoulittlemaid.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.EntityHitResult;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.gui.AnimationRouletteScreen;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.internal.gui.ModelSettingsScreen;
import org.openysm.showcase.internal.gui.ModernAnimationRouletteScreen;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

/** A single wheel's session-bound maid and the model whose actions and forms it exposes. */
public final class MaidRoulette {
    private final ShowcaseMaidClient.Target target;
    private final ShowcaseMaidAnimatable animatable;
    private final ModelAssembly assembly;

    private MaidRoulette(ShowcaseMaidClient.Target target, ShowcaseMaidAnimatable animatable, ModelAssembly assembly) {
        this.target = target;
        this.animatable = animatable;
        this.assembly = assembly;
    }

    public static boolean openAimed(Minecraft client) {
        var maid = aimedMaid(client);
        if (maid == null) return false;
        open(client, maid);
        return true;
    }

    public static void open(Minecraft client, LivingEntity entity) {
        var target = ShowcaseMaidClient.bind(entity);
        if (target == null) {
            showUnavailable(client);
            return;
        }
        if (openReady(client, target)) return;
        if (target.isBot()) client.gui.setScreen(new BotActionScreen(target));
        else showUnavailable(client);
    }

    private static boolean openReady(Minecraft client, ShowcaseMaidClient.Target target) {
        var animatable = target.animatable();
        var assembly = animatable == null ? null : animatable.getModelAssembly();
        if (assembly == null) return false;
        var roulette = new MaidRoulette(target, animatable, assembly);
        client.gui.setScreen(GeneralConfig.effectiveModernRoulette()
                ? new ModernAnimationRouletteScreen(roulette) : new AnimationRouletteScreen(roulette));
        return true;
    }

    /** Commands can target an off-camera bot whose model has not yet been requested. */
    private static final class BotActionScreen extends Screen {
        private final ShowcaseMaidClient.Target target;
        private int ticks;

        BotActionScreen(ShowcaseMaidClient.Target target) {
            super(Component.translatable("gui.openysm_showcase.showcase.bot.target", target.name()));
            this.target = target;
        }

        @Override protected void init() {
            addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.showcase.bot.skin"), button -> {
                var bot = target.living();
                if (bot != null) minecraft.gui.setScreen(new MaidModelScreen(bot));
            }).bounds(width / 2 - 60, height / 2 + 14, 120, 20).build());
        }

        @Override public void tick() {
            if (!target.canLocalEdit()) {
                onClose();
                showUnavailable(minecraft);
                return;
            }
            target.refreshMissingLook();
            // This screen is an authorized preview. It stops requesting the moment it closes.
            if (openReady(minecraft, target)) return;
            ticks++;
        }

        @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
            boolean missing = !target.awaitingLook() && target.currentModel().isEmpty();
            String hint = missing ? "bot.choose_model" : ticks > 200 ? "maid.model_missing" : "maid.loading";
            g.centeredText(font, title, width / 2, height / 2 - 28, 0xFFFFFFFF);
            g.centeredText(font, Component.translatable("gui.openysm_showcase.showcase." + hint),
                    width / 2, height / 2 - 6, 0xFFDDDDDD);
            super.extractRenderState(g, mouseX, mouseY, partialTick);
        }
    }

    public static boolean shouldOutline(TamableAnimal maid) {
        var client = Minecraft.getInstance();
        return client.hitResult instanceof EntityHitResult hit && hit.getEntity() == maid && aimedMaid(client) == maid;
    }

    private static @Nullable TamableAnimal aimedMaid(Minecraft client) {
        var player = client.player;
        if (!(client.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof TamableAnimal maid)
                || player == null || player.isSpectator() || !player.isShiftKeyDown()
                || client.gui.screen() != null || client.gui.overlay() != null
                || maid.isInvisibleTo(player) || !ShowcaseMaidClient.canEdit(maid)) return null;
        return maid;
    }

    public ShowcaseMaidAnimatable animatable() { return animatable; }

    public ModelAssembly assembly() { return assembly; }

    public Component title() {
        return Component.translatable(target.isBot() ? "gui.openysm_showcase.showcase.bot.target"
                : "gui.openysm_showcase.showcase.maid.target", target.name());
    }

    public Component lockLabel() {
        return Component.translatable(locked() ? "gui.openysm_showcase.roulette.lock_on" : "gui.openysm_showcase.roulette.lock_off");
    }

    public boolean locked() { return target.locked(); }

    public void toggleLock() {
        if (ensureValid()) target.toggleLock();
    }

    public void play(String key) {
        if (ensureValid()) {
            target.play(key);
            Minecraft.getInstance().gui.setScreen(null);
        }
    }

    public void openSettings(Screen wheel, String group) {
        if (!ensureValid()) return;
        Minecraft.getInstance().gui.setScreen(new ModelSettingsScreen(assembly, animatable, wheel, group) {
            @Override
            public void tick() {
                if (ensureValid()) super.tick();
            }

            @Override
            public void onClose() {
                if (ensureValid()) super.onClose();
            }

            @Override
            public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
                return !ensureValid() || super.mouseClicked(event, doubleClick);
            }

            @Override
            public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
                return !ensureValid() || super.mouseDragged(event, deltaX, deltaY);
            }

            @Override
            public boolean mouseReleased(MouseButtonEvent event) {
                return !ensureValid() || super.mouseReleased(event);
            }

            @Override
            public boolean keyPressed(KeyEvent event) {
                return !ensureValid() || super.keyPressed(event);
            }
        });
    }

    public boolean ensureValid() {
        if (target.active() && target.living() != null && target.canLocalEdit()
                && target.animatable() == animatable && animatable.getModelAssembly() == assembly) return true;
        var client = Minecraft.getInstance();
        client.gui.setScreen(null);
        showUnavailable(client);
        return false;
    }

    private static void showUnavailable(Minecraft client) {
        if (client.player != null) client.player.sendSystemMessage(
                Component.translatable("gui.openysm_showcase.showcase.maid.action_unavailable"));
    }
}
