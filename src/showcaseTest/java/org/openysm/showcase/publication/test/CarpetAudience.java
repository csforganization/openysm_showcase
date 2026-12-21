package org.openysm.showcase.publication.test;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import org.openysm.showcase.publication.LookProtocol.Playback;
import org.openysm.showcase.publication.client.CarpetTargets;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

/** The OP and the fresh observers run in separate JVMs with independent signal directories. */
final class CarpetAudience {
    private record Frame(RemotePlayer entity, String model, String texture, Playback playback) {}
    private static Frame submitted;
    private RemotePlayer previous;
    private ShowcaseMaidClient.Target editor;
    private int ticks;

    static void drawn(RemotePlayer player) {
        if (!player.getGameProfile().name().equals("ProbeBot")) return;
        var look = ShowcaseMaidClient.peekLook(player);
        if (look == null) return;
        submitted = new Frame(player, look.model(), look.texture(), ShowcaseMaidClient.renderedPlayback(player, look));
    }

    static boolean drew(RemotePlayer bot, String model) {
        return submitted != null && submitted.entity == bot && submitted.model.equals(model);
    }

    void observe(Minecraft client, RemotePlayer bot) {
        if (bot == null || !CarpetTargets.isBot(bot)) return;
        if (ShowcaseMaidClient.bind(bot) != null || ShowcaseMaidClient.canEdit(bot)) {
            throw new AssertionError("Non-OP observer was allowed to edit the bot");
        }
        client.player.lookAt(EntityAnchorArgument.Anchor.EYES, bot.position().add(0, 1, 0));
        Frame frame = submitted;
        if (frame == null || frame.entity != bot) return;
        if (!Signals.read("observe").equals(bot.getUUID() + " " + frame.model)) {
            throw new AssertionError("Submitted a different public body: " + bot.getUUID() + " " + frame.model);
        }
        if (Signals.has("reported")) {
            if (!Signals.has("draw-reported")) Signals.write("draw-reported", frame.model);
            return;
        }
        var playback = frame.playback;
        if (Signals.has("expect-idle")) {
            if (playback.locked() || !playback.action().isEmpty()) throw new AssertionError("Unexpected resumption: " + playback);
        } else if (!playback.locked() || !playback.action().equals("extra2") || playback.end() != -1) {
            throw new AssertionError("Expected the locked loop on the submitted body: " + playback);
        }
        String texture = frame.texture;
        if (!"surface".equals(texture) && !"accent".equals(texture)) throw new AssertionError("Wrong texture: " + texture);
        if (!Signals.has("draw-" + texture)) Signals.write("draw-" + texture, frame.model);
    }

    void swap(Minecraft client, RemotePlayer player) {
        if (Signals.has("shadow-denied")) return;
        var connection = client.player.connection;
        if (editor == null) {
            if (player == null || !ShowcaseMaidClient.canEdit(player)) return;
            editor = ShowcaseMaidClient.bind(player);
            if (editor == null || !editor.active()) throw new AssertionError("OP did not regain bot access");
            previous = player;
            connection.sendCommand("player ProbeBot kill");
            return;
        }
        if (!Signals.has("bot-removed")) {
            if (player != null) return;
            if (editor.active() || CarpetTargets.isBot(previous)) throw new AssertionError("Bot binding outlived removal");
            Signals.write("bot-removed", previous.getUUID().toString());
            return;
        }
        boolean shadow = Signals.has("human-denied");
        if (player == null || player == previous) return;
        if (!previous.getUUID().equals(player.getUUID()) || !previous.isRemoved() || previous.getId() == player.getId()) {
            throw new AssertionError("Expected a replacement entity with the exact same profile");
        }
        var ordinary = ShowcaseClient.appearance(player.getUUID());
        if (editor.active() || CarpetTargets.isBot(player) || ShowcaseMaidClient.bind(player) != null
                || ShowcaseMaidClient.peekLook(player) != null || submitted != null && submitted.entity == player
                || ordinary != null && !ordinary.sha256().isEmpty() || client.gui.screen() != null) {
            throw new AssertionError("Inherited bot controls or body on " + (shadow ? "shadow" : "real player"));
        }
        // The OP must still have permission on the neighboring bot, or the negative check is vacuous.
        if (client.level.players().stream().noneMatch(other -> other.getGameProfile().name().equals("ProbeSide")
                && ShowcaseMaidClient.canEdit(other))) throw new AssertionError("Missing positive permission control");
        if (ticks++ == 0) {
            connection.sendCommand("player ProbeBot skin");
            connection.sendCommand("player ProbeBot action");
        }
        if (ticks < 25) return;
        Signals.write(shadow ? "shadow-denied" : "human-denied", Integer.toString(player.getId()));
        previous = player;
        ticks = 0;
    }
}
