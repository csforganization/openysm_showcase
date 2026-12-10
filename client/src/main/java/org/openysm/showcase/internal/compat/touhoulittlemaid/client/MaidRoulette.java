package org.openysm.showcase.internal.compat.touhoulittlemaid.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.EntityHitResult;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.gui.AnimationRouletteScreen;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.config.GeneralConfig;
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
        var target = ShowcaseMaidClient.bind(maid);
        if (target == null) {
            showUnavailable(client);
            return true;
        }
        var animatable = target.animatable();
        var assembly = animatable == null ? null : animatable.getModelAssembly();
        if (assembly == null) {
            showUnavailable(client);
        } else {
            var roulette = new MaidRoulette(target, animatable, assembly);
            client.gui.setScreen(GeneralConfig.effectiveModernRoulette()
                    ? new ModernAnimationRouletteScreen(roulette) : new AnimationRouletteScreen(roulette));
        }
        return true;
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
        return Component.translatable("gui.openysm_showcase.showcase.maid.target", target.name());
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
