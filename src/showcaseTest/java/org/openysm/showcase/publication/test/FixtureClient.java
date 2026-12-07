package org.openysm.showcase.publication.test;

import org.openysm.showcase.NativeLibLoader;
import org.openysm.showcase.client.input.AnimationRouletteKey;
import org.openysm.showcase.client.input.DebugAnimationKey;
import org.openysm.showcase.client.input.ExtraPlayerRenderKey;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;

import java.util.List;

/** Records the real client reaching Fabric's PLAY state. */
public final class FixtureClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        String role = System.getProperty("showcase.test.role");
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (Boolean.getBoolean("showcase.test.verifyBindings")) {
                var mappings = List.of(AnimationRouletteKey.KEY_LOCK, DebugAnimationKey.KEY_MAPPING, ExtraPlayerRenderKey.KEY_MAPPING);
                List<String> saved = mappings.stream().map(KeyMapping::saveString).toList();
                boolean defaultsUnbound = mappings.stream().allMatch(key -> key.getDefaultKey().getValue() == -1);
                boolean assignmentsCorrect = role.equals("ViewerB")
                        ? saved.equals(List.of("key.keyboard.f6", "key.keyboard.f7", "key.keyboard.f8"))
                        : mappings.stream().allMatch(KeyMapping::isUnbound);
                boolean matches = defaultsUnbound && assignmentsCorrect && AnimationRouletteKey.KEY_ROULETTE.saveString().equals("key.keyboard.z");
                Signals.write("key-bindings-" + role, matches + " " + saved);
            }
            Signals.write("renderer-" + role, NativeLibLoader.isLoaded() ? "native" : "fallback");
            Signals.write("joined-" + role, handler.getConnection().getRemoteAddress().toString());
        });
    }
}
