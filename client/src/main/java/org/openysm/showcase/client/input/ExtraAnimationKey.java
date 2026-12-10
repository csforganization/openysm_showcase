package org.openysm.showcase.client.input;

import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.event.AnimationLockEvent;
import org.openysm.showcase.client.gui.AnimationRouletteScreen;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SPlayAnimationPacket;
import org.openysm.showcase.resource.models.ModelProperties;
import org.openysm.showcase.util.InputUtil;
import org.openysm.showcase.util.data.OrderedStringMap;
import com.google.common.collect.Lists;
import com.mojang.blaze3d.platform.InputConstants;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.client.ClientRawInputEvent;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.player.LocalPlayer;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.client.KeyMappingFactory;

import java.util.List;

public final class ExtraAnimationKey {

    public static final List<KeyMapping> KEY_MAPPINGS = Lists.newArrayList();

    private static boolean initialized = false;

    private ExtraAnimationKey() {
    }

    public static List<KeyMapping> getKeyMappings() {
        if (!initialized) {
            initialized = true;
            if (OpenYsmShowcase.isAvailable()) {
                for (int i = 0; i <= 7; i++) {
                    KeyMapping eventMapping = KeyMappingFactory.createInGameNone(String.format("key.openysm_showcase.extra_animation.%d.desc", Integer.valueOf(i)), InputConstants.Type.KEYSYM, -1, KeyMappingFactory.YSM_CATEGORY);
                    KEY_MAPPINGS.add(eventMapping);
                }
            }
        }
        return KEY_MAPPINGS;
    }

    public static void register() {
        if (PlatformAPI.isServer()) {
            return;
        }
        ClientRawInputEvent.KEY_PRESSED.register((client, action, event) -> {
            onKeyInput(action, event);
            return EventResult.pass();
        });
    }

    private static void onKeyInput(int action, KeyEvent event) {
        if (!OpenYsmShowcase.isAvailable() || !InputUtil.isPlayerReady()) {
            return;
        }
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        for (KeyMapping eventMapping : KEY_MAPPINGS) {
            if (action == 1 && InputUtil.isKeyPressed(event, eventMapping) && localPlayer != null
                    && !ShowcaseClient.isLocalVanilla() && !AnimationLockEvent.isPlayerMoving(localPlayer)) {
                PlayerCapability.get(localPlayer).ifPresent(cap -> {
                    ModelAssembly modelAssembly = cap.getModelAssembly();
                    if (modelAssembly == null) return;
                    int index = KEY_MAPPINGS.indexOf(eventMapping);
                    ModelProperties modelProperties = modelAssembly.getModelData().getModelProperties();
                    OrderedStringMap<String, String> map = modelProperties.getExtraAnimation();
                    if (map.size() > index) {
                        String rouletteKey = map.getKeyAt(index);
                        if ("#return".equals(rouletteKey)) {
                            if (ShowcaseModels.playSelectedAction("")) return;
                            if (YSMChannelClientImpl.isClientConnected()) {
                                YSMChannelClientImpl.sendToServer(C2SPlayAnimationPacket.createDefault());
                            } else {
                                cap.requestModelSwitch(StringPool.EMPTY);
                            }
                            return;
                        }
                        if (rouletteKey.startsWith("#") && modelProperties.getExtraAnimationClassify().containsKey(rouletteKey.substring(1))) {
                            AnimationRouletteScreen.setInitialSubmenu(rouletteKey.substring(1));
                            Minecraft.getInstance().gui.setScreen(new AnimationRouletteScreen(modelProperties.getExtraAnimationButtons(), modelProperties.getExtraAnimationClassify(), modelAssembly, cap));
                            return;
                        }
                        if (ShowcaseModels.playSelectedAction(rouletteKey)) return;
                        if (YSMChannelClientImpl.isClientConnected()) {
                            YSMChannelClientImpl.sendToServer(new C2SPlayAnimationPacket(index, StringPool.EMPTY));
                        } else {
                            cap.requestModelSwitch(rouletteKey);
                        }
                    }
                });
                return;
            }
        }
    }
}