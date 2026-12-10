package org.openysm.showcase.internal.gui;

import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.event.AnimationLockEvent;
import org.openysm.showcase.client.gui.ModelMetadataPresenter;
import org.openysm.showcase.client.gui.button.FlatColorButton;
import org.openysm.showcase.client.input.AnimationRouletteKey;
import org.openysm.showcase.client.input.ExtraAnimationKey;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SPlayAnimationPacket;
import org.openysm.showcase.resource.models.forms.ExtraAnimationButtons;
import org.openysm.showcase.util.data.OrderedStringMap;
import com.google.common.collect.Lists;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.openysm.showcase.internal.api.client.KeyMappingFactory;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.compat.touhoulittlemaid.client.MaidRoulette;
import org.openysm.showcase.internal.gpu.Pie;

import java.util.LinkedList;
import java.util.List;
import java.util.Map;

public class ModernAnimationRouletteScreen extends Screen {

    private static final Identifier settingsIcon = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/settings.png");
    private static final Identifier lockIcon = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/lock.png");
    private static final Identifier unlockIcon = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/unlock.png");

    private static final LinkedList<Pair<String, Integer>> playerNavigation = Lists.newLinkedList();
    private static String lastModelId = StringPool.EMPTY;

    private final LinkedList<Pair<String, Integer>> navigationStack;
    private final @Nullable MaidRoulette maid;

    private int centerX;
    private int centerY;

    private int hoveredIndex = -1;
    private int hoveredGearIndex = -1;
    private int hoveredPathSegment = -1;
    private boolean hoveredPrev;
    private boolean hoveredNext;

    private Pair<String, Integer> currentNavEntry;

    private final OrderedStringMap<String, String> currentProperties;
    private final Map<String, ExtraAnimationButtons> renderGroups;
    private final Map<String, OrderedStringMap<String, String>> textProperties;
    private final AnimatableEntity<?> animatableModel;
    private final ModelAssembly renderContext;

    public ModernAnimationRouletteScreen(String modelId, ModelAssembly modelAssembly, AnimatableEntity<?> animatable) {
        this(modelAssembly, animatable, playerNavigationFor(modelId), null);
    }

    public ModernAnimationRouletteScreen(MaidRoulette maid) {
        this(maid.assembly(), maid.animatable(), new LinkedList<>(), maid);
    }

    private ModernAnimationRouletteScreen(ModelAssembly modelAssembly, AnimatableEntity<?> animatable,
                                          LinkedList<Pair<String, Integer>> navigation, @Nullable MaidRoulette maid) {
        super(maid == null ? Component.literal("YSM Roulette") : maid.title());
        this.navigationStack = navigation;
        this.maid = maid;
        this.renderContext = modelAssembly;
        this.animatableModel = animatable;
        this.textProperties = modelAssembly.getModelData().getModelProperties().getExtraAnimationClassify();
        this.renderGroups = modelAssembly.getModelData().getModelProperties().getExtraAnimationButtons();
        if (navigationStack.isEmpty()) navigationStack.add(MutablePair.of(StringPool.EMPTY, 0));
        this.currentNavEntry = navigationStack.peekLast();
        if (this.textProperties.containsKey(this.currentNavEntry.getLeft())) {
            this.currentProperties = this.textProperties.get(this.currentNavEntry.getLeft());
        } else {
            this.currentProperties = modelAssembly.getModelData().getModelProperties().getExtraAnimation();
            navigationStack.clear();
            navigationStack.add(MutablePair.of(StringPool.EMPTY, this.currentNavEntry.getRight()));
            this.currentNavEntry = navigationStack.peekLast();
        }
    }

    private static LinkedList<Pair<String, Integer>> playerNavigationFor(String modelId) {
        if (!lastModelId.equals(modelId)) {
            playerNavigation.clear();
            lastModelId = modelId;
        }
        return playerNavigation;
    }

    @Override
    protected void init() {
        this.centerX = this.width / 2;
        this.centerY = this.height / 2;
        if (currentNavEntry.getRight() >= pageCount()) currentNavEntry.setValue(0);
        if (maid != null) {
            addRenderableWidget(new FlatColorButton(centerX + 52, Math.min(centerY + 101, height - 19), 60, 18,
                    Component.translatable("gui.openysm_showcase.roulette.stop"), button -> maid.play("")));
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (maid != null) maid.ensureValid();
    }

    private int pageCount() {
        return Math.max(1, (currentProperties.size() + 7) / 8);
    }

    private int page() {
        return currentNavEntry.getRight();
    }

    private float sliceStartOffset() {
        return -Pie.tau / 16.0f;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (GeneralConfig.BLUR_GUI != null && GeneralConfig.BLUR_GUI.get()) {
            extractBlurredBackground(graphics);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        updateHover(mouseX, mouseY);
        renderSlices(g);
        renderLabels(g);
        renderCenter(g, mouseX, mouseY);
        renderPageButtons(g);
        renderPathAndPage(g, mouseX, mouseY);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    private void updateHover(int mouseX, int mouseY) {
        float dx = mouseX - centerX;
        float dy = mouseY - centerY;
        float r = (float) Math.sqrt(dx * dx + dy * dy);
        float ang = (float) Math.atan2(dy, dx);
        if (ang < 0.0f) ang += Pie.tau;
        ang = (ang - sliceStartOffset() + Pie.tau) % Pie.tau;
        int idx = Mth.clamp((int) (ang / (Pie.tau / 8.0f)), 0, 7);

        hoveredIndex = -1;
        hoveredGearIndex = -1;
        int absoluteIdx = idx + page() * 8;
        if (absoluteIdx < currentProperties.size() && r >= 22.0f && r <= 100.0f) {
            boolean hasGear = currentProperties.getValueAt(absoluteIdx).startsWith("#");
            if (hasGear && r <= 46.0f) hoveredGearIndex = absoluteIdx;
            else hoveredIndex = absoluteIdx;
        }

        float prevDx = mouseX - (centerX - 128.0f);
        float nextDx = mouseX - (centerX + 128.0f);
        float btnDy = mouseY - centerY;
        hoveredPrev = page() > 0 && (prevDx * prevDx + btnDy * btnDy) <= 16.0f * 16.0f;
        hoveredNext = (page() + 1) * 8 < currentProperties.size() && (nextDx * nextDx + btnDy * btnDy) <= 16.0f * 16.0f;
    }

    private void renderSlices(GuiGraphicsExtractor g) {
        float sliceSpan = Pie.tau / 8.0f;
        for (int i = 0; i < 8; i++) {
            int absoluteIdx = i + page() * 8;
            if (absoluteIdx >= currentProperties.size()) {
                drawSlice(g, i, sliceSpan, 22.0f, 100.0f, 0x30000000);
                continue;
            }
            boolean isHover = absoluteIdx == hoveredIndex;
            boolean gearHover = absoluteIdx == hoveredGearIndex;
            boolean isSubmenu = currentProperties.getKeyAt(absoluteIdx).startsWith("#");
            boolean hasGear = currentProperties.getValueAt(absoluteIdx).startsWith("#");
            int mainColor = isHover ? (isSubmenu ? 0xD0FFCC00 : 0xB0FFFFFF) : (isSubmenu ? 0x70552200 : 0x60000000);
            if (hasGear) {
                int gearColor = gearHover ? 0xD0FFCC00 : 0x80333333;
                drawSlice(g, i, sliceSpan, 46.0f, 100.0f, mainColor);
                drawSlice(g, i, sliceSpan, 22.0f, 46.0f, gearColor);
                drawSettingsIcon(g, i, sliceSpan, gearHover);
            } else {
                drawSlice(g, i, sliceSpan, 22.0f, 100.0f, mainColor);
            }
        }
    }

    private void drawSlice(GuiGraphicsExtractor g, int sliceIndex, float sliceSpan, float inner, float outer, int color) {
        float start = sliceStartOffset() + sliceIndex * sliceSpan + 0.02f;
        float end = sliceStartOffset() + (sliceIndex + 1) * sliceSpan - 0.02f;
        Pie.draw(g, centerX, centerY, inner, outer, start, end, color);
    }

    private void drawSettingsIcon(GuiGraphicsExtractor g, int sliceIndex, float sliceSpan, boolean hover) {
        float mid = sliceStartOffset() + (sliceIndex + 0.5f) * sliceSpan;
        float r = 34.0f;
        int ix = centerX + (int) (r * Math.cos(mid)) - 8;
        int iy = centerY + (int) (r * Math.sin(mid)) - 8;
        int tint = hover ? 0xFFFFFF99 : 0xFFFFFFFF;
        g.blit(RenderPipelines.GUI_TEXTURED, settingsIcon, ix, iy, 0.0f, 0.0f, 16, 16, 32, 32, 32, 32, tint);
    }

    private void renderLabels(GuiGraphicsExtractor g) {
        float sliceSpan = Pie.tau / 8.0f;
        for (int i = 0; i < 8; i++) {
            int absoluteIdx = i + page() * 8;
            if (absoluteIdx >= currentProperties.size()) continue;
            float midAngle = sliceStartOffset() + (i + 0.5f) * sliceSpan;
            boolean hasGear = currentProperties.getValueAt(absoluteIdx).startsWith("#");
            boolean isSubmenuLink = currentProperties.getKeyAt(absoluteIdx).startsWith("#");
            float labelR = (hasGear ? 46.0f : 22.0f) * 0.5f + 50.0f;
            int lx = centerX + (int) (labelR * Math.cos(midAngle));
            int ly = centerY + (int) (labelR * Math.sin(midAngle));
            String text = displayLabel(absoluteIdx);
            if (StringUtils.isBlank(text)) continue;
            MutableComponent comp = Component.literal(text);
            if (isSubmenuLink) comp = comp.withStyle(ChatFormatting.GOLD);
            boolean showKey = maid == null && page() == 0 && navigationStack.size() == 1 && absoluteIdx < ExtraAnimationKey.KEY_MAPPINGS.size();
            int wrapWidth = (int) ((100.0f - (hasGear ? 46.0f : 22.0f)) * 0.9f);
            List<FormattedCharSequence> lines = this.font.split(comp, wrapWidth);
            int totalH = lines.size() * 9 + (showKey ? 10 : 0);
            int lineY = ly - totalH / 2;
            for (FormattedCharSequence line : lines) {
                g.text(this.font, line, lx - this.font.width(line) / 2, lineY, 0xFFFFFFFF, true);
                lineY += 9;
            }
            if (showKey) renderKeyBinding(g, absoluteIdx, lx, lineY + 1);
        }
    }

    private void renderKeyBinding(GuiGraphicsExtractor g, int slot, int x, int y) {
        if (slot >= ExtraAnimationKey.KEY_MAPPINGS.size()) return;
        KeyMapping km = ExtraAnimationKey.KEY_MAPPINGS.get(slot);
        MutableComponent label = Component.literal("[ ").withStyle(ChatFormatting.YELLOW);
        if (km.isUnbound()) label.append(Component.translatable("key.openysm_showcase.extra_animation.none"));
        else label.append(km.getTranslatedKeyMessage());
        label.append(" ]");
        g.centeredText(this.font, label, x, y, 0xFFCFB058);
    }

    private String displayLabel(int absoluteIdx) {
        String key = currentProperties.getKeyAt(absoluteIdx);
        String value = currentProperties.getValueAt(absoluteIdx);
        String display = value;
        if (value.startsWith("#")) {
            String sub = value.substring(1);
            if (renderGroups.containsKey(sub)) display = renderGroups.get(sub).getName();
        }
        if (StringUtils.isBlank(display)) display = key;
        return ModelMetadataPresenter.getLocalizedModelString(renderContext, "properties.extra_animation.%s".formatted(key), display);
    }

    private void renderCenter(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (maid != null || animatableModel.getEntity() instanceof Player) {
            boolean locked = maid != null ? maid.locked() : AnimationLockEvent.isLocked();
            Identifier tex = locked ? lockIcon : unlockIcon;
            g.blit(RenderPipelines.GUI_TEXTURED, tex, centerX - 16, centerY - 16, 0.0f, 0.0f, 32, 32, 64, 64, 64, 64);
            if (maid != null && isCenter(mouseX, mouseY)) {
                g.setTooltipForNextFrame(font, maid.lockLabel(), mouseX, mouseY);
            }
        } else {
            g.centeredText(this.font, Component.translatable("gui.openysm_showcase.roulette.stop"), centerX, centerY - 4, 0xFFFFFFFF);
        }
    }

    private void renderPageButtons(GuiGraphicsExtractor g) {
        if (pageCount() <= 1) return;
        drawPageButton(g, centerX - 128.0f, centerY, page() > 0, hoveredPrev, "<");
        drawPageButton(g, centerX + 128.0f, centerY, (page() + 1) * 8 < currentProperties.size(), hoveredNext, ">");
    }

    private void drawPageButton(GuiGraphicsExtractor g, float cx, float cy, boolean enabled, boolean hover, String arrow) {
        int color = !enabled ? 0x40000000 : (hover ? 0xD0FFFFFF : 0x90000000);
        Pie.draw(g, cx, cy, 0.0f, 16.0f, 0.0f, Pie.tau, color);
        int textColor = enabled ? (hover ? 0xFF000000 : 0xFFFFFFFF) : 0x60FFFFFF;
        g.centeredText(this.font, arrow, (int) cx, (int) cy - 4, textColor);
    }

    private void renderPathAndPage(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        layoutAndDrawPath(g, mouseX, mouseY);
        String pageStr = String.format("%d/%d", page() + 1, pageCount());
        g.centeredText(this.font, Component.literal(pageStr).withStyle(ChatFormatting.AQUA), centerX, centerY + 108, 0xFFFFFFFF);
    }

    private void layoutAndDrawPath(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int pathY = centerY - 118;
        if (maid != null) {
            int titleY = Math.max(2, centerY - 132);
            g.centeredText(font, getTitle(), centerX, titleY, 0xFFFFCC55);
            pathY = Math.max(pathY, titleY + 12);
        }
        String prefix = Component.translatable("gui.openysm_showcase.roulette.path.prefix").getString();
        String rootLabel = Component.translatable("gui.openysm_showcase.roulette.path.root").getString();
        int prefixW = this.font.width(prefix);
        int sep = this.font.width(" > ");
        int total = prefixW;
        for (int i = 0; i < navigationStack.size(); i++) {
            String s = navigationStack.get(i).getLeft();
            total += this.font.width(StringUtils.isBlank(s) ? rootLabel : s);
            if (i < navigationStack.size() - 1) total += sep;
        }
        int x = centerX - total / 2;
        g.text(this.font, prefix, x, pathY, 0xFFFFFFFF, true);
        x += prefixW;

        hoveredPathSegment = -1;
        for (int i = 0; i < navigationStack.size(); i++) {
            String raw = navigationStack.get(i).getLeft();
            String s = StringUtils.isBlank(raw) ? rootLabel : raw;
            int w = this.font.width(s);
            boolean isLast = i == navigationStack.size() - 1;
            boolean hover = mouseX >= x && mouseX < x + w && mouseY >= pathY - 2 && mouseY < pathY + 10;
            int color = isLast ? 0xFFFFCC00 : (hover ? 0xFFFFFFFF : 0xFFAAAAAA);
            g.text(this.font, s, x, pathY, color, true);
            if (hover && !isLast) {
                g.fill(x, pathY + 9, x + w, pathY + 10, color);
                hoveredPathSegment = i;
            }
            x += w;
            if (i < navigationStack.size() - 1) {
                g.text(this.font, " > ", x, pathY, 0xFF888888, true);
                x += sep;
            }
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != 0) return super.mouseClicked(event, doubleClick);
        if (maid != null && (!maid.ensureValid() || super.mouseClicked(event, doubleClick))) return true;
        double mouseX = event.x(), mouseY = event.y();
        updateHover((int) mouseX, (int) mouseY);
        if (hoveredPrev) {
            playClick();
            previousPage();
            return true;
        }
        if (hoveredNext) {
            playClick();
            nextPage();
            return true;
        }
        if (hoveredPathSegment >= 0 && hoveredPathSegment < navigationStack.size() - 1) {
            playClick();
            navigateTo(hoveredPathSegment);
            return true;
        }
        if (hoveredGearIndex >= 0) {
            playClick();
            String value = currentProperties.getValueAt(hoveredGearIndex);
            if (value.startsWith("#")) {
                String sub = value.substring(1);
                if (renderGroups.containsKey(sub)) {
                    if (maid != null) maid.openSettings(this, sub);
                    else Minecraft.getInstance().gui.setScreen(new ModelSettingsScreen(renderContext, animatableModel, this, sub));
                    return true;
                }
            }
        }
        if (hoveredIndex >= 0) {
            playClick();
            String key = currentProperties.getKeyAt(hoveredIndex);
            if ("#return".equals(key)) navigateBack();
            else if (key.startsWith("#")) navigateToSubmenu(key);
            else playAnimation(key);
            return true;
        }
        if (isCenter(mouseX, mouseY)) {
            if (maid != null) {
                maid.toggleLock();
            } else if (animatableModel.getEntity() instanceof Player) {
                AnimationLockEvent.toggleLock();
            } else {
                YSMChannelClientImpl.sendToServer(C2SPlayAnimationPacket.createWithIndex(animatableModel.getEntity().getId()));
                onClose();
            }
            return true;
        }
        return maid == null && super.mouseClicked(event, doubleClick);
    }

    private boolean isCenter(double mouseX, double mouseY) {
        double dx = mouseX - centerX;
        double dy = mouseY - centerY;
        return dx * dx + dy * dy <= 22.0 * 22.0;
    }

    private void navigateTo(int targetIndex) {
        while (navigationStack.size() > targetIndex + 1) navigationStack.removeLast();
        reopenGroup();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (delta == 0.0) return false;
        if (delta < 0.0) nextPage(); else previousPage();
        return true;
    }

    private void previousPage() {
        currentNavEntry.setValue(Math.max(0, page() - 1));
    }

    private void nextPage() {
        if ((page() + 1) * 8 < currentProperties.size()) currentNavEntry.setValue(page() + 1);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (maid == null && KeyMappingFactory.isActiveAndMatches(AnimationRouletteKey.KEY_ROULETTE, event)) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    private void navigateToSubmenu(String value) {
        if (navigationStack.size() > 5) {
            LocalPlayer p = Minecraft.getInstance().player;
            if (p != null) p.sendSystemMessage(Component.translatable("gui.openysm_showcase.roulette.too_long"));
            return;
        }
        String sub = value.substring(1);
        if (textProperties.get(sub) != null) {
            navigationStack.addLast(MutablePair.of(sub, 0));
            reopenGroup();
        }
    }

    private void navigateBack() {
        if (navigationStack.size() > 1) {
            navigationStack.removeLast();
            reopenGroup();
            return;
        }
        Minecraft.getInstance().gui.setScreen(null);
    }

    private void reopenGroup() {
        Minecraft.getInstance().gui.setScreen(new ModernAnimationRouletteScreen(renderContext, animatableModel, navigationStack, maid));
    }

    private void playAnimation(String key) {
        if (maid != null) {
            maid.play(key);
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        boolean handled = animatableModel.getEntity() == player && ShowcaseModels.playSelectedAction(key);
        if (!handled && YSMChannelClientImpl.isClientConnected()) {
            Pair<String, Integer> last = navigationStack.peekLast();
            String submenu = (last != null && StringUtils.isNotBlank(last.getLeft())) ? last.getLeft() : StringPool.EMPTY;
            Entity entity = animatableModel.getEntity();
            if (entity instanceof Player) YSMChannelClientImpl.sendToServer(new C2SPlayAnimationPacket(hoveredIndex, submenu));
            else YSMChannelClientImpl.sendToServer(new C2SPlayAnimationPacket(hoveredIndex, submenu, entity.getId()));
        } else if (!handled && player != null) {
            PlayerCapability.get(player).ifPresent(cap -> cap.requestModelSwitch(key));
        }
        if (player != null && GeneralConfig.PRINT_ANIMATION_ROULETTE_MSG.get()) {
            player.sendSystemMessage(Component.translatable("message.openysm_showcase.model.animation_roulette.play", key));
        }
        Minecraft.getInstance().gui.setScreen(null);
    }

    private void playClick() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
