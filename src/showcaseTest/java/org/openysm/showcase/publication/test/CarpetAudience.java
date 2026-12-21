package org.openysm.showcase.publication.test;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.publication.LookProtocol.Playback;
import org.openysm.showcase.publication.client.CarpetTargets;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

/** The OP and the fresh observers run in separate JVMs with independent signal directories. */
final class CarpetAudience {
    private record Frame(RemotePlayer entity, String model, String texture, Playback playback) {}
    private static Frame submitted;
    static boolean replacing;
    static int nativeFrames;
    private RemotePlayer previous;
    private ShowcaseMaidClient.Target editor;
    private int ticks;

    static void drawn(RemotePlayer player) {
        if (!player.getGameProfile().name().equals("ProbeBot")) return;
        var look = ShowcaseMaidClient.peekLook(player);
        if (look == null) return;
        if (look.model().startsWith("showcase:") && (submitted == null || !submitted.model.equals(look.model()))) {
            var model = ((MaidRenderAttachment) player).openysm_showcase$getAnimatable().getCurrentModel();
            var mesh = model.getGeoModel();
            var data = model.getMatrixData();
            boolean[] visible = new boolean[mesh.bakedBones().size()];
            int vertices = 0;
            for (int step = 0; step < visible.length; step++) {
                int i = mesh.boneAtEvaluationStep(step);
                var bone = mesh.bakedBones().get(i);
                int parent = bone.parentIdx;
                visible[i] = parent < 0 || visible[parent] && data[parent * 12 + 10] == 0;
                for (int j = 6; j <= 8; j++) visible[i] &= Float.isFinite(data[i * 12 + j]) && data[i * 12 + j] != 0;
                if (visible[i]) for (var cube : bone.cubes) for (var quad : cube.quads) vertices += quad.positions.length / 3;
            }
            if (vertices == 0) return;
            Signals.write("bot-geometry", look.model() + " vertices=" + vertices + " native=" + nativeFrames);
        }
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
        if (!frame.model.startsWith("showcase:")) return; // Cold public bodies can show the server default.
        if (!Signals.read("observe").equals(bot.getUUID() + " " + frame.model)) {
            throw new AssertionError("Submitted a different public body: " + bot.getUUID() + " " + frame.model);
        }
        if (Signals.has("reported")) {
            if (++ticks == 12) Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    image.writeToFile(Signals.path("bot-public.png"));
                    Signals.write("draw-reported", frame.model);
                } catch (java.io.IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            });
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
