package org.openysm.showcase.publication.test;

import net.minecraft.client.player.RemotePlayer;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

/** Exercise inheritance and real world submissions before the normal off-camera upload probe. */
final class CarpetDefaults {
    private int phase = -1;
    private long request;
    private String firstBody;

    boolean exercise(RemotePlayer bot, RemotePlayer side, ShowcaseMaidClient.Target editor) {
        if (ShowcaseMaidClient.pending(request)) return false;
        String bundled = BundledModels.key("misc/3_default_boy");
        var page = ShowcaseClient.manager();
        var policy = ShowcaseClient.policy();
        switch (phase) {
            case -1 -> {
                if (!CarpetAudience.drew(bot, policy.defaultModel())) return false;
                check(editor.currentTexture().equals(policy.defaultTexture()), "Default skin mismatch");
                request = editor.changeTexture(editor.currentLook(), "blue");
            }
            case 0 -> {
                check("maid_texture_changed".equals(ShowcaseMaidClient.status(request))
                        && editor.currentTexture().equals("blue") && !editor.inheritsDefaultMode(), "First texture edit failed");
                request = editor.selectModel(bundled, "", null);
            }
            case 1 -> {
                check("published".equals(ShowcaseMaidClient.status(request)), ShowcaseMaidClient.status(request));
                if (!CarpetAudience.drew(bot, bundled)) return false;
                request = ShowcaseClient.manage(0);
            }
            case 2, 3, 4, 5 -> {
                if (page == null || page.requestId() != request) return false;
                String expectedStatus = switch (phase) { case 2 -> "ok"; case 4 -> "limits_changed"; default -> "updated"; };
                Mode expected = phase == 2 || phase == 5 ? Mode.PUBLIC : Mode.VANILLA;
                check(page.status().equals(expectedStatus) && ShowcaseClient.managerBotMode() == expected, "Wrong policy " + page);
                check(ShowcaseMaidClient.bind(side).mode() == expected && editor.mode() == Mode.PUBLIC
                        && editor.currentModel().equals(bundled), "Updated an explicit selection or missed an inherited one");
                if (phase == 5) request = editor.selectModel("default", "", null);
                else request = ShowcaseClient.changeLimits(page, page.limits(), page.defaultMode(), page.defaultMaidMode(),
                        phase == 3 ? Mode.PUBLIC : expected, phase == 2 ? Mode.VANILLA : Mode.PUBLIC,
                        page.publicLookExpiryDays(), page.maidDeathLookExpiryDays());
            }
            case 6 -> {
                check("published".equals(ShowcaseMaidClient.status(request)), ShowcaseMaidClient.status(request));
                if (!CarpetAudience.drew(bot, "default")) return false;
                if (!Signals.has("carpet-model")) return true;
                CarpetAudience.replacing = true;
                request = publish(editor, "probe-body", "surface");
            }
            case 7 -> {
                check("published".equals(ShowcaseMaidClient.status(request)), ShowcaseMaidClient.status(request));
                var look = ShowcaseMaidClient.peekLook(bot);
                if (look == null || !look.model().startsWith("showcase:") || !CarpetAudience.drew(bot, look.model())) return false;
                firstBody = look.model();
                String name = Signals.read("carpet-model");
                var assembly = ClientModelManager.getModelContext(ClientModelCatalog.localKey(name)).orElse(null);
                if (assembly == null) return false;
                var bundle = assembly.getAnimationBundle();
                String texture = bundle.getDefaultTextureName();
                if (texture == null || !bundle.getTextures().containsKey(texture)) texture = bundle.getTextures().getKeyAt(0);
                request = publish(editor, name, texture);
            }
            case 8 -> {
                check("published".equals(ShowcaseMaidClient.status(request)), ShowcaseMaidClient.status(request));
                var look = ShowcaseMaidClient.peekLook(bot);
                if (look == null || !look.model().startsWith("showcase:") || firstBody.equals(look.model())
                        || !CarpetAudience.drew(bot, look.model())) return false;
                CarpetAudience.replacing = false;
                check(CarpetAudience.nativeFrames == 0, "Bot briefly reverted to vanilla during replacement");
                Signals.write("bot-reported", look.model());
            }
            default -> { return Signals.has("reported-ready"); }
        }
        check(request != 0, "Request not accepted at " + phase);
        Signals.write("bot-defaults", Integer.toString(++phase));
        return false;
    }

    private static long publish(ShowcaseMaidClient.Target editor, String name, String texture) {
        String key = ClientModelCatalog.localKey(name);
        return editor.selectModel(key, texture, ClientModelManager.localShowcaseSourceHash(key));
    }

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }
}
