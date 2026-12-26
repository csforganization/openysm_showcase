package org.openysm.showcase.publication.server;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.publication.LookProtocol.BotPanel;
import org.openysm.showcase.publication.LookProtocol.BotTarget;
import org.openysm.showcase.publication.server.ShowcaseServer.Peer;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Optional Carpet/GCA adapter. All tracking and authorization use the live server objects, never player names alone. */
final class CarpetBots {
    private static final Field SHADOW = shadowField();
    private static final InventoryAccess INVENTORY = inventoryAccess();

    private static @Nullable Field shadowField() {
        if (!FabricLoader.getInstance().isModLoaded("carpet")) return null;
        try {
            var type = Class.forName("carpet.patches.EntityPlayerMPFake", false, CarpetBots.class.getClassLoader());
            var field = type.getField("isAShadow");
            if (ServerPlayer.class.isAssignableFrom(type) && field.getType() == boolean.class) return field;
        } catch (ReflectiveOperationException | LinkageError | SecurityException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Unsupported Carpet fake player API", failure);
        }
        return null;
    }

    private record InventoryAccess(Class<?> menu, Class<?> container, Field target) {}

    private static @Nullable InventoryAccess inventoryAccess() {
        if (SHADOW == null || !FabricLoader.getInstance().isModLoaded("gca")) return null;
        try {
            String prefix = "dev.dubhe.gugle.carpet.tools.player.";
            var loader = CarpetBots.class.getClassLoader();
            var menu = Class.forName(prefix + "PlayerInventoryMenu", false, loader);
            var container = Class.forName(prefix + "PlayerInventoryContainer", false, loader);
            var target = Class.forName(prefix + "PlayerContainer", false, loader).getDeclaredField("player");
            if (target.getDeclaringClass().isAssignableFrom(container) && target.getType() == ServerPlayer.class
                    && target.trySetAccessible()) return new InventoryAccess(menu, container, target);
        } catch (ReflectiveOperationException | LinkageError | SecurityException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Unsupported GCA inventory API", failure);
        }
        return null;
    }

    static boolean fake(@Nullable ServerPlayer player) {
        return SHADOW != null && SHADOW.getDeclaringClass().isInstance(player);
    }

    static boolean live(@Nullable ServerPlayer target) {
        if (!fake(target) || !target.isAlive() || target.isRemoved()) return false;
        try {
            return !SHADOW.getBoolean(target) && target.level().getEntity(target.getUUID()) == target
                    && target.level().getServer().getPlayerList().getPlayer(target.getUUID()) == target;
        } catch (IllegalAccessException ignored) {
            return false;
        }
    }

    static boolean supported(Peer peer) {
        return SHADOW != null && peer.connection.isAcceptingMessages()
                && ServerPlayNetworking.canSend(peer.player(), BotTarget.TYPE);
    }

    // Carpet registers in Commands.<init> at RETURN, after Fabric's ordinary command callback.
    static void install(MinecraftServer server, Function<UUID, Peer> peers) {
        if (SHADOW == null) return;
        var root = server.getCommands().getDispatcher().getRoot().getChild("player");
        if (root == null || !(root.getChild("player") instanceof ArgumentCommandNode<?, ?> argument)
                || !(argument.getType() instanceof StringArgumentType)) return;
        var player = root.getChild("player");
        boolean added = attach(player, "skin", BotPanel.SKIN, peers);
        added |= attach(player, "action", BotPanel.ACTION, peers);
        if (added) {
            // On /reload vanilla may already have sent the rebuilt tree to the connected clients.
            for (var viewer : server.getPlayerList().getPlayers()) {
                if (!fake(viewer)) server.getCommands().sendCommands(viewer);
            }
        }
    }

    private static boolean attach(CommandNode<CommandSourceStack> player, String name, BotPanel panel,
                                  Function<UUID, Peer> peers) {
        if (player.getChild(name) != null) return false;
        player.addChild(Commands.literal(name).executes(context -> {
            var source = context.getSource();
            var actor = source.getPlayer();
            if (actor == null || fake(actor)) return fail(source, "请在游戏中以玩家身份使用此命令。");
            if (!mayUse(actor)) return fail(source, "你当前不能使用 Carpet 的 /player 命令。");
            var target = source.getServer().getPlayerList().getPlayerByName(StringArgumentType.getString(context, "player"));
            if (!live(target)) return fail(source, "目标必须是在线且存活的普通 Carpet 假人，不能是真人或影子。");
            var peer = peers.apply(actor.getUUID());
            if (peer == null || peer.player() != actor || peer.bots == null || !supported(peer)) {
                return fail(source, "请使用支持假人外观的 Showcase 客户端连接服务器。");
            }
            if (!tracking(actor, target)) return fail(source, "请靠近同一维度中的目标假人后再试。");
            peer.bots.track(target, true);
            peer.bots.notify(target, panel, true, -1);
            return 1;
        }).build());
        return true;
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    static boolean mayUse(ServerPlayer actor) {
        if (!actor.isAlive() || actor.isRemoved()) return false;
        // The actual Carpet predicate reads commandPlayer at invocation time (true/false/ops/0..4).
        var root = actor.level().getServer().getCommands().getDispatcher().getRoot().getChild("player");
        if (root == null || root.getChild("player") == null) return false;
        var source = actor.createCommandSourceStack();
        return root.canUse(source) && root.getChild("player").canUse(source);
    }

    private static boolean tracking(ServerPlayer viewer, ServerPlayer target) {
        return viewer != target && viewer.level() == target.level() && PlayerLookup.tracking(target).contains(viewer);
    }

    private record Binding(ServerPlayer target, boolean editable) {}

    private final Peer peer;
    private final ShowcaseMaidServer appearances;
    private final Map<UUID, Binding> tracked = new HashMap<>();
    private AbstractContainerMenu inventory;

    CarpetBots(Peer peer, ShowcaseMaidServer appearances) {
        this.peer = peer;
        this.appearances = appearances;
    }

    boolean bound(ServerPlayer target) {
        var binding = tracked.get(target.getUUID());
        return binding != null && binding.target == target && supported(peer) && live(target)
                && target.level() == peer.player().level();
    }

    boolean mayEdit(ServerPlayer target) {
        return bound(target) && tracking(peer.player(), target) && mayUse(peer.player());
    }

    void initial() {
        var player = peer.player();
        Boolean editable = null;
        for (var target : player.level().getServer().getPlayerList().getPlayers()) {
            if (!live(target) || !tracking(player, target)) continue;
            if (editable == null) editable = mayUse(player);
            track(target, editable);
        }
    }

    void start(ServerPlayer target) {
        if (supported(peer) && live(target) && tracking(peer.player(), target)) track(target, mayUse(peer.player()));
    }

    private void track(ServerPlayer target, boolean editable) {
        var previous = tracked.get(target.getUUID());
        if (previous != null && previous.target != target) {
            stop(previous.target);
            previous = null;
        }
        if (previous != null && previous.editable == editable) return;
        tracked.put(target.getUUID(), new Binding(target, editable));
        notify(target, BotPanel.TRACK, editable, -1);
        if (previous == null) appearances.botAppearance(peer, target);
        else if (!editable) {
            inventory = null;
            appearances.cancelBotEdit(peer, target);
        }
    }

    void stop(ServerPlayer target) {
        var binding = tracked.get(target.getUUID());
        if (binding == null || binding.target != target) return;
        tracked.remove(target.getUUID());
        untrack(target);
    }

    private void untrack(ServerPlayer target) {
        inventory = null;
        appearances.stopBotTracking(peer, target);
        if (supported(peer)) notify(target, BotPanel.REMOVE, false, -1);
    }

    // Reconcile permissions and events missed while vanilla was replacing connection.player.
    // PlayerLookup copies a whole tracker set, so obtain it once per bot, not once per pair.
    static void reconcile(MinecraftServer server, Collection<Peer> peers) {
        if (SHADOW == null || peers.isEmpty()) return;
        Map<ServerPlayer, Collection<ServerPlayer>> watchers = null;
        for (var target : server.getPlayerList().getPlayers()) {
            if (!live(target)) continue;
            if (watchers == null) watchers = new HashMap<>();
            var tracking = PlayerLookup.tracking(target);
            watchers.put(target, tracking.size() > 8 && !(tracking instanceof java.util.Set<?>)
                    ? new java.util.HashSet<>(tracking) : tracking);
        }
        for (var peer : peers) {
            var bots = peer.bots;
            if (bots == null || watchers == null && bots.tracked.isEmpty()) continue;
            var player = peer.player();
            if (!supported(peer) || server.getPlayerList().getPlayer(peer.id) != player) continue;
            for (var it = bots.tracked.values().iterator(); it.hasNext();) {
                var target = it.next().target;
                if (watchers == null || target.level() != player.level()
                        || !watchers.getOrDefault(target, List.of()).contains(player)) {
                    it.remove();
                    bots.untrack(target);
                }
            }
            if (watchers == null) continue;
            Boolean editable = null;
            for (var entry : watchers.entrySet()) {
                var target = entry.getKey();
                if (target.level() != player.level() || !entry.getValue().contains(player)) continue;
                if (editable == null) editable = mayUse(player);
                bots.track(target, editable);
            }
        }
    }

    static boolean hasInventoryIntegration() { return INVENTORY != null; }

    void checkInventory() {
        if (INVENTORY == null || !supported(peer)) return;
        var menu = peer.player().containerMenu;
        if (inventory != menu) inventory = null;
        if (inventory != null || !(menu instanceof ChestMenu chest)
                || !INVENTORY.menu.isInstance(menu) || !INVENTORY.container.isInstance(chest.getContainer())) return;
        try {
            if (INVENTORY.target.get(chest.getContainer()) instanceof ServerPlayer target && mayEdit(target)) {
                track(target, true);
                notify(target, BotPanel.INVENTORY, true, menu.containerId);
                inventory = menu;
            }
        } catch (IllegalAccessException ignored) {
            // An incompatible menu must never fall back to a nearby entity or a chest title.
        }
    }

    private void notify(ServerPlayer target, BotPanel panel, boolean editable, int containerId) {
        ServerPlayNetworking.send(peer.player(), new BotTarget(target.getUUID(), target.getId(), panel, editable, containerId));
    }
}
