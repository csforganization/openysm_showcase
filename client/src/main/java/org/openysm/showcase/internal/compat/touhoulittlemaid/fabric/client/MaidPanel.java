package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.TamableAnimal;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Optional binding to the native client API of the version checked by MaidIntegration. */
public final class MaidPanel {
    private static final String NATIVE = "com.github.tartaricacid.touhoulittlemaid.";
    private static final Identifier ATLAS = Identifier.fromNamespaceAndPath(MaidIntegration.NAMESPACE,
            "textures/gui/maid_gui_button.png");
    private static Constructor<? extends CustomPacketPayload> openGui;

    private MaidPanel() {}

    @SuppressWarnings("unchecked") // INIT's generic argument is verified against the exact native callback below.
    public static void register() {
        if (!MaidIntegration.supported() || openGui != null) return;
        try {
            Class<?> event = Class.forName(NATIVE + "api.event.client.MaidContainerGuiEvent");
            Class<?> init = Class.forName(event.getName() + "$Init");
            Class<?> callback = Class.forName(init.getName() + "$Callback");
            Method onInit = callback.getMethod("onInit", init);
            Method getGui = init.getMethod("getGui");
            Method left = init.getMethod("getLeftPos");
            Method top = init.getMethod("getTopPos");
            Method getMaid = getGui.getReturnType().asSubclass(Screen.class).getMethod("getMaid");
            getMaid.getReturnType().asSubclass(TamableAnimal.class);
            Method add = init.getMethod("addButton", String.class, AbstractWidget.class);
            if (onInit.getReturnType() != void.class || add.getReturnType() != void.class
                    || left.getReturnType() != int.class || top.getReturnType() != int.class) {
                throw new NoSuchMethodException("Unexpected Liequan maid GUI event signature");
            }
            var imageButton = Class.forName(NATIVE + "client.gui.widget.button.TouhouImageButton")
                    .asSubclass(Button.class).getConstructor(int.class, int.class, int.class, int.class,
                            int.class, int.class, int.class, Identifier.class, int.class, int.class,
                            Button.OnPress.class, Component.class);
            var packet = Class.forName(NATIVE + "network.message.OpenMaidGuiPackage")
                    .asSubclass(CustomPacketPayload.class).getConstructor(int.class);
            Object listener = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback},
                    (proxy, method, args) -> {
                        if (method.equals(onInit)) {
                            try {
                                Object payload = args[0];
                                Screen panel = (Screen) getGui.invoke(payload);
                                var maid = (TamableAnimal) getMaid.invoke(panel);
                                if (maid != null && ShowcaseMaidClient.canEdit(maid)) {
                                    var label = Component.translatable("gui.openysm_showcase.showcase.maid.title");
                                    Button button = imageButton.newInstance((int) left.invoke(payload) + 42,
                                            (int) top.invoke(payload) + 14, 9, 9, 72, 43, 10, ATLAS, 256, 256,
                                            (Button.OnPress) ignored -> open(panel, maid), label);
                                    button.setTooltip(Tooltip.create(label));
                                    add.invoke(payload, "openysm_showcase:maid_model", button);
                                }
                            } catch (ReflectiveOperationException | LinkageError e) {
                                OpenYsmShowcase.LOGGER.warn("Could not add the OpenYSM maid button", e);
                            }
                            return null;
                        }
                        return switch (method.getName()) {
                            case "equals" -> proxy == args[0];
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "toString" -> "OpenYSM maid GUI listener";
                            default -> throw new UnsupportedOperationException(method.toString());
                        };
                    });
            ((Event<Object>) event.getField("INIT").get(null)).register(listener);
            openGui = packet;
        } catch (ReflectiveOperationException | ClassCastException | LinkageError e) {
            OpenYsmShowcase.LOGGER.warn("Could not bind the Liequan maid GUI API", e);
        }
    }

    private static void open(Screen panel, TamableAnimal maid) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.gui.screen() != panel || maid.level() != client.level
                || client.level.getEntity(maid.getId()) != maid || !ShowcaseMaidClient.canEdit(maid)) return;
        var screen = new MaidModelScreen(maid);
        client.player.closeContainer();
        client.gui.setScreen(screen);
    }

    static boolean reopen(TamableAnimal maid) {
        var player = Minecraft.getInstance().player;
        // Match the native packet's ownership, wakefulness, and strict five-block limit.
        if (openGui == null || player == null || !maid.isOwnedBy(player) || maid.isSleeping()
                || player.distanceToSqr(maid) >= 25.0) return false;
        try {
            var payload = openGui.newInstance(maid.getId());
            if (!ClientPlayNetworking.canSend(payload.type())) return false;
            ClientPlayNetworking.send(payload);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            OpenYsmShowcase.LOGGER.warn("Could not reopen the Liequan maid menu", e);
            return false;
        }
    }
}
