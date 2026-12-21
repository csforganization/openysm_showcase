package org.openysm.showcase.publication.client;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import org.openysm.showcase.internal.compat.touhoulittlemaid.client.MaidRoulette;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.publication.LookProtocol.BotPanel;
import org.openysm.showcase.publication.LookProtocol.BotTarget;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One connection and dimension. Player names, skins, profiles and container titles are not proof of identity. */
public final class CarpetTargets {
    private record Binding(RemotePlayer entity, boolean editable) {}
    private final Map<UUID, Binding> tracked = new HashMap<>();
    private final Minecraft client;
    private final ShowcaseMaidClient session;
    private ContainerScreen inventory;
    private RemotePlayer inventoryBot;
    private Button skin;

    CarpetTargets(Minecraft client, ShowcaseMaidClient session) {
        this.client = client;
        this.session = session;
    }

    public static boolean isBot(Entity entity) {
        if (!(entity instanceof RemotePlayer)) return false;
        var session = ShowcaseClient.maids();
        return session != null && session.bots.binding(entity) != null;
    }

    private Binding binding(Entity entity) {
        Binding bound = tracked.get(entity.getUUID());
        return bound != null && bound.entity == entity && !entity.isRemoved() && entity.level() == client.level
                && client.level.getEntity(entity.getId()) == entity ? bound : null;
    }

    boolean tracking(UUID id) { return tracked.containsKey(id); }

    boolean editable(Entity entity) {
        Binding bound = binding(entity);
        return bound != null && bound.editable && client.player != null && client.player.isAlive() && entity.isAlive();
    }

    public static boolean shouldOutline(RemotePlayer bot) {
        return aimed(Minecraft.getInstance(), bot) && ShowcaseMaidClient.canEdit(bot);
    }

    private static boolean aimed(Minecraft client, Entity entity) {
        return client.hitResult instanceof EntityHitResult hit && hit.getEntity() == entity
                && client.player != null && client.player.isShiftKeyDown() && client.gui.screen() == null
                && client.gui.overlay() == null && !client.player.isSpectator() && !entity.isInvisibleTo(client.player)
                && isBot(entity);
    }

    public static boolean openAimed(Minecraft client) {
        if (!(client.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof RemotePlayer bot)
                || !aimed(client, bot)) return false;
        if (ShowcaseMaidClient.canEdit(bot)) MaidRoulette.open(client, bot);
        else client.player.sendSystemMessage(Component.translatable("gui.openysm_showcase.showcase.bot.share_owner"));
        return true;
    }

    void receive(BotTarget target) {
        if (client.level == null || client.player == null) return;
        Binding previous = tracked.get(target.uuid());
        if (target.panel() == BotPanel.REMOVE) {
            if (previous != null && previous.entity.getId() == target.entityId()) forget(previous.entity);
            return;
        }
        if (!(client.level.getEntity(target.entityId()) instanceof RemotePlayer bot) || bot.isRemoved()
                || !target.uuid().equals(bot.getUUID())) return;
        if (target.panel() == BotPanel.TRACK) {
            if (previous != null && previous.entity != bot) forget(previous.entity);
            tracked.put(target.uuid(), new Binding(bot, target.editable()));
            return;
        }
        if (!target.editable() || !ShowcaseMaidClient.canEdit(bot)) return;
        if (target.panel() == BotPanel.INVENTORY) {
            // A GCA inventory is a generic chest on the client. Bind to this exact open menu, not the next chest.
            if (!(client.gui.screen() instanceof ContainerScreen screen) || screen.getMenu() != client.player.containerMenu
                    || screen.getMenu().containerId != target.containerId()) return;
            clearButton();
            inventory = screen;
            inventoryBot = bot;
            updateButton();
        } else if (client.gui.screen() == null && client.gui.overlay() == null) {
            if (target.panel() == BotPanel.SKIN) client.gui.setScreen(new MaidModelScreen(bot));
            if (target.panel() == BotPanel.ACTION) MaidRoulette.open(client, bot);
        }
    }

    private boolean validMenu() {
        return inventory != null && client.gui.screen() == inventory && client.player != null
                && client.player.containerMenu == inventory.getMenu() && ShowcaseMaidClient.canEdit(inventoryBot);
    }

    private void updateButton() {
        if (!validMenu()) {
            clearButton();
            return;
        }
        var widgets = Screens.getWidgets(inventory);
        if (skin == null || !widgets.contains(skin)) {
            // Right end of the player's inventory label row. Keep the title, GCA slots and side panels free.
            int height = 114 + inventory.getMenu().getRowCount() * 18;
            int x = (inventory.width - 176) / 2 + 126;
            int y = (inventory.height - height) / 2 + height - 97;
            skin = Button.builder(Component.translatable("gui.openysm_showcase.showcase.bot.skin"), button -> {
                if (button != skin || !validMenu() || !inventory.getMenu().getCarried().isEmpty()) return;
                var screen = new MaidModelScreen(inventoryBot);
                clearButton();
                client.player.closeContainer();
                client.gui.setScreen(screen);
            }).bounds(x, y, 42, 14).tooltip(Tooltip.create(Component.translatable(
                    "gui.openysm_showcase.showcase.bot.target", inventoryBot.getDisplayName()))).build();
            widgets.add(skin);
        }
        skin.active = inventory.getMenu().getCarried().isEmpty();
    }

    private void clearButton() {
        if (skin != null) Screens.getWidgets(inventory).remove(skin);
        skin = null;
        inventory = null;
        inventoryBot = null;
    }

    private void forget(RemotePlayer bot) {
        tracked.remove(bot.getUUID());
        session.gone(bot.getUUID(), Long.MAX_VALUE);
        if (inventoryBot == bot) clearButton();
    }

    void tick() {
        if (inventory != null) updateButton();
        tracked.values().removeIf(bound -> {
            if (binding(bound.entity) != null) return false;
            session.gone(bound.entity.getUUID(), Long.MAX_VALUE);
            return true;
        });
    }

    void clear() {
        clearButton();
        tracked.clear();
    }
}
