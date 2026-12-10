package org.openysm.showcase.client.gui;

import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.event.AnimationLockEvent;
import org.openysm.showcase.client.gui.button.AnimationSlider;
import org.openysm.showcase.client.gui.button.ConfigCheckBox;
import org.openysm.showcase.client.gui.button.FlatColorButton;
import org.openysm.showcase.client.gui.button.FlatIconButton;
import org.openysm.showcase.client.input.AnimationRouletteKey;
import org.openysm.showcase.client.input.ExtraAnimationKey;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.mixin.client.ScreenAccessor;
import org.openysm.showcase.molang.parser.ParseException;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SPlayAnimationPacket;
import org.openysm.showcase.internal.gui.molang.MolangOption;
import org.openysm.showcase.resource.models.ModelProperties;
import org.openysm.showcase.resource.models.forms.AbstractConfig;
import org.openysm.showcase.resource.models.forms.CheckboxConfig;
import org.openysm.showcase.resource.models.forms.ExtraAnimationButtons;
import org.openysm.showcase.resource.models.forms.RadioConfig;
import org.openysm.showcase.resource.models.forms.RangeConfig;
import org.openysm.showcase.util.data.OrderedStringMap;
import com.google.common.collect.Lists;
import org.openysm.showcase.internal.gpu.Pie;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.api.client.KeyMappingFactory;
import org.openysm.showcase.internal.compat.touhoulittlemaid.client.MaidRoulette;
import org.openysm.showcase.internal.gui.ModelSettingsScreen;

import java.util.*;
import java.util.function.Consumer;

public class AnimationRouletteScreen extends Screen {

    private static final String SUBMENU_PREFIX = "#";

    private static final String RETURN_KEY = "#return";

    private static final String CONFIG_TITLE_FORMAT = "properties.extra_animation_buttons.%s.config_forms.%d.title";

    private static final String CONFIG_DESC_FORMAT = "properties.extra_animation_buttons.%s.config_forms.%d.description";

    private static final String CONFIG_LABEL_FORMAT = "properties.extra_animation_buttons.%s.config_forms.%d.labels.%d";

    private static final LinkedList<Pair<String, Integer>> playerNavigation = Lists.newLinkedList();

    private static String lastModelId = StringPool.EMPTY;

    private final LinkedList<Pair<String, Integer>> navigationStack;

    @Nullable
    private final MaidRoulette maid;

    private final AnimatableEntity<?> animatableModel;
    private final ModelAssembly renderContext;

    private int centerX;

    private int centerY;

    private int hoveredIndex;

    private int hoveredConfigIndex;

    private ExtraAnimationButtons currentConfigGroup;

    private Pair<String, Integer> currentNavEntry;

    private int configScrollOffset;

    private int maxConfigScroll;

    private int formLayoutRevision;

    @Nullable
    private FlatColorButton scrollUpButton;

    @Nullable
    private FlatColorButton scrollDownButton;

    private final OrderedStringMap<String, String> currentProperties;

    private final Map<String, ExtraAnimationButtons> renderGroups;

    private final Map<String, OrderedStringMap<String, String>> textProperties;

    public AnimationRouletteScreen(Map<String, ExtraAnimationButtons> groups, Map<String, OrderedStringMap<String, String>> properties,
                                   ModelAssembly assembly, AnimatableEntity<?> animatable) {
        this(groups, properties, assembly, animatable, playerNavigation, null);
    }

    public AnimationRouletteScreen(String modelId, ModelAssembly assembly, AnimatableEntity<?> animatable) {
        this(assembly.getModelData().getModelProperties(), assembly, animatable, playerNavigationFor(modelId), null);
    }

    public AnimationRouletteScreen(MaidRoulette maid) {
        this(maid.assembly().getModelData().getModelProperties(), maid.assembly(), maid.animatable(), new LinkedList<>(), maid);
    }

    private AnimationRouletteScreen(ModelProperties model, ModelAssembly assembly, AnimatableEntity<?> animatable,
                                    LinkedList<Pair<String, Integer>> navigation, @Nullable MaidRoulette maid) {
        this(model.getExtraAnimationButtons(), model.getExtraAnimationClassify(), assembly, animatable, navigation, maid);
    }

    private AnimationRouletteScreen(Map<String, ExtraAnimationButtons> groups, Map<String, OrderedStringMap<String, String>> properties,
                                    ModelAssembly assembly, AnimatableEntity<?> animatable,
                                    LinkedList<Pair<String, Integer>> navigation, @Nullable MaidRoulette maid) {
        super(maid == null ? Component.literal("Animation Roulette GUI") : maid.title());
        this.hoveredIndex = -1;
        this.hoveredConfigIndex = -1;
        this.renderContext = assembly;
        this.animatableModel = animatable;
        this.textProperties = properties;
        this.renderGroups = groups;
        this.navigationStack = navigation;
        this.maid = maid;
        var entry = navigation.peekLast();
        if (entry != null && this.textProperties.containsKey(entry.getLeft())) {
            this.currentProperties = this.textProperties.get(entry.getLeft());
        } else {
            this.currentProperties = assembly.getModelData().getModelProperties().getExtraAnimation();
            navigation.clear();
            entry = MutablePair.of(StringPool.EMPTY, entry == null ? 0 : entry.getRight());
            navigation.add(entry);
        }
        this.currentNavEntry = entry;
    }

    private static LinkedList<Pair<String, Integer>> playerNavigationFor(String modelId) {
        if (!lastModelId.equals(modelId)) {
            playerNavigation.clear();
            lastModelId = modelId;
        }
        return playerNavigation;
    }

    public void init() {
        formLayoutRevision++;
        clearWidgets();
        this.centerX = (this.width / 2) - 70;
        this.centerY = (this.height / 2) - 8;
        if (this.currentProperties.size() < (this.currentNavEntry.getRight().intValue() * 8) + 1) {
            this.currentNavEntry.setValue(0);
        }
        if (this.currentProperties.size() <= this.hoveredIndex) {
            this.hoveredIndex = 0;
        }
        if (maid != null) {
            addRenderableWidget(new FlatColorButton(centerX - 26, centerY - 10, 52, 20, Component.empty(), button -> maid.toggleLock()) {
                @Override
                public Component getMessage() { return maid.lockLabel(); }
            });
            addRenderableWidget(new FlatColorButton(centerX - 30, Math.min(centerY + 118, height - 20), 60, 18,
                    Component.translatable("gui.openysm_showcase.roulette.stop"), button -> maid.play("")));
        } else if (this.animatableModel.getEntity() instanceof Player) {
            addRenderableWidget(new FlatColorButton(this.centerX - 20, this.centerY - 10, 40, 20, Component.empty(), button -> {
                AnimationLockEvent.toggleLock();
            }) {
                @NotNull
                public Component getMessage() {
                    if (AnimationLockEvent.isLocked()) {
                        return Component.translatable("gui.openysm_showcase.roulette.lock_on");
                    }
                    return Component.translatable("gui.openysm_showcase.roulette.lock_off");
                }
            });
        } else {
            addRenderableWidget(new FlatColorButton(this.centerX - 20, this.centerY - 10, 40, 20, Component.translatable("gui.openysm_showcase.roulette.stop"), button2 -> {
                YSMChannelClientImpl.sendToServer(C2SPlayAnimationPacket.createWithIndex(this.animatableModel.getEntity().getId()));
                onClose();
            }));
        }
        addRenderableWidget(new FlatColorButton(this.centerX + 125, this.centerY - 102, 30, 30, Component.literal("<"), button3 -> {
            previousPage();
        }));
        addRenderableWidget(new FlatColorButton(this.centerX + 240, this.centerY - 102, 30, 30, Component.literal(">"), button4 -> {
            nextPage();
        }));
        addRenderableWidget(new FlatColorButton(this.centerX + 125, this.centerY - 70, 145, 22, Component.translatable("gui.openysm_showcase.model.return"), button5 -> {
            navigateBack();
        }));
        if (this.currentConfigGroup != null) {
            this.scrollUpButton = new FlatColorButton(this.centerX + 242, this.centerY - 46, 28, 60, Component.literal("↑"), button6 -> {
                scrollConfigUp(50);
                if (this.configScrollOffset == 0 && this.scrollUpButton != null) {
                    this.scrollUpButton.active = false;
                }
                if (this.scrollDownButton != null) {
                    this.scrollDownButton.active = true;
                }
            });
            this.scrollDownButton = new FlatColorButton(this.centerX + 242, this.centerY + 50, 28, 60, Component.literal("↓"), button7 -> {
                scrollConfigDown(50);
                if (this.configScrollOffset == this.maxConfigScroll && this.scrollDownButton != null) {
                    this.scrollDownButton.active = false;
                }
                if (this.scrollUpButton != null) {
                    this.scrollUpButton.active = true;
                }
            });
            addRenderableWidget(this.scrollUpButton);
            addRenderableWidget(this.scrollDownButton);
            int[] iArr = {-46};
            int[] iArr2 = {0};
            String buttonId = this.currentConfigGroup.getId();
            AbstractConfig[] forms = this.currentConfigGroup.getConfigForms();
            for (int formIndex = 0; formIndex < forms.length; formIndex++) {
                renderConfigFormItem(buttonId, formIndex, forms[formIndex], iArr, iArr2);
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (maid != null) maid.ensureValid();
    }

    private void renderConfigFormItem(String buttonId, int formIndex, AbstractConfig abstractConfig, int[] iArr, int[] iArr2) {
        int revision = formLayoutRevision;
        if (abstractConfig instanceof CheckboxConfig config) {
            executeExpression(abstractConfig.getValue(), str -> {
                this.minecraft.execute(() -> {
                    if (maid != null && (this.minecraft.gui.screen() != this || revision != formLayoutRevision)) return;
                    addRenderableWidget(createCheckbox(buttonId, formIndex, config, str, iArr, iArr2));
                    iArr[0] = iArr[0] + 14;
                    iArr2[0] = iArr2[0] + 1;
                    this.maxConfigScroll = Math.max(0, iArr[0] - 110);
                });
            });
        }
        if (abstractConfig instanceof RangeConfig config) {
            executeExpression(abstractConfig.getValue(), str2 -> {
                this.minecraft.execute(() -> {
                    if (maid != null && (this.minecraft.gui.screen() != this || revision != formLayoutRevision)) return;
                    addRenderableWidget(createSlider(buttonId, formIndex, config, str2, iArr, iArr2));
                    iArr[0] = iArr[0] + 17;
                    iArr2[0] = iArr2[0] + 1;
                    this.maxConfigScroll = Math.max(0, iArr[0] - 110);
                });
            });
        }
        if (abstractConfig instanceof RadioConfig config) {
            executeExpression(abstractConfig.getValue(), str3 -> {
                this.minecraft.execute(() -> {
                    if (maid != null && (this.minecraft.gui.screen() != this || revision != formLayoutRevision)) return;
                    renderRadioGroup(buttonId, formIndex, config, str3, iArr, iArr2);
                });
            });
        }
    }

    private void renderRadioGroup(String buttonId, int formIndex, RadioConfig radioConfig, String str, int[] iArr, int[] iArr2) {
        int iRound = Math.round(parseFloatValue(str));
        OrderedStringMap<String, String> orderedStringMap = radioConfig.getLabels();
        if (iRound < 0 || orderedStringMap.size() < iRound) {
            iRound = 0;
        }
        int iMax = 0;
        int i = 0;
        Iterator<String> it = orderedStringMap.getKeys().iterator();
        while (it.hasNext()) {
            iMax = Math.max(iMax, this.font.width(ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_LABEL_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0]), Integer.valueOf(i)), it.next())) + 16);
            i++;
        }
        if (iMax == 0) {
            iMax = 115;
        }
        int iMax2 = Math.max(1, 115 / iMax);
        String str2 = ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_TITLE_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0])), radioConfig.getTitle());
        String str3 = ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_DESC_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0])), radioConfig.getDescription());
        MutableComponent mutableComponentLiteral = Component.literal(str2);
        Tooltip tooltipCreate = Tooltip.create(Component.literal(str3));
        int size = ((((orderedStringMap.size() - 1) / iMax2) + 1) * 14) + 14;
        FlatIconButton iconButton = new FlatIconButton(this.centerX + 125, this.centerY + iArr[0], size, mutableComponentLiteral);
        iconButton.setTooltip(tooltipCreate);
        addRenderableOnly(iconButton);
        int rowY = iArr[0] + 14;
        int idx = 0;
        while (idx < orderedStringMap.size()) {
            MutableComponent mutableComponentLiteral2 = Component.literal(ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_LABEL_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0]), Integer.valueOf(idx)), orderedStringMap.getKeyAt(idx)));
            String str4 = orderedStringMap.getValueAt(idx);
            int optionIndex = idx;
            boolean isSelected = iRound == idx;
            int iRound2 = Math.round(110.0f / iMax2);
            ConfigCheckBox configCheckBox = new ConfigCheckBox(this.centerX + 127 + (iRound2 * (idx % iMax2)), this.centerY + rowY, iRound2, mutableComponentLiteral2, bool -> {
                MolangOption.executeForm(this.animatableModel, buttonId, formIndex, radioConfig, optionIndex, str4);
                init();
            });
            configCheckBox.setStateTriggered(isSelected);
            addRenderableWidget(configCheckBox);
            if (idx % iMax2 == iMax2 - 1) {
                rowY += 14;
            }
            idx++;
        }
        iArr[0] = iArr[0] + size + 3;
        iArr2[0] = iArr2[0] + 1;
        this.maxConfigScroll = Math.max(0, iArr[0] - 110);
    }

    @NotNull
    private AnimationSlider createSlider(String buttonId, int formIndex, RangeConfig rangeConfig, String str, int[] iArr, int[] iArr2) {
        String str2 = ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_TITLE_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0])), rangeConfig.getTitle());
        String str3 = ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_DESC_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0])), rangeConfig.getDescription());
        MutableComponent mutableComponentLiteral = Component.literal(str2);
        Tooltip tooltipCreate = Tooltip.create(Component.literal(str3));
        AnimationSlider animationSlider = new AnimationSlider(this.centerX + 125, this.centerY + iArr[0], mutableComponentLiteral, parseFloatValue(str),
                rangeConfig.getStep(), rangeConfig.getMin(), rangeConfig.getMax(), value -> MolangOption.executeForm(
                        this.animatableModel, buttonId, formIndex, rangeConfig, (float) value, rangeConfig.getValue() + "=" + value));
        animationSlider.setTooltip(tooltipCreate);
        return animationSlider;
    }

    @NotNull
    private ConfigCheckBox createCheckbox(String buttonId, int formIndex, CheckboxConfig checkboxConfig, String str, int[] iArr, int[] iArr2) throws NumberFormatException {
        String str3 = ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_TITLE_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0])), checkboxConfig.getTitle());
        String str4 = ModelMetadataPresenter.getLocalizedModelString(this.renderContext, CONFIG_DESC_FORMAT.formatted(this.currentConfigGroup.getId(), Integer.valueOf(iArr2[0])), checkboxConfig.getDescription());
        MutableComponent mutableComponentLiteral = Component.literal(str3);
        Tooltip tooltipCreate = Tooltip.create(Component.literal(str4));
        float parsedValue = parseFloatValue(str);
        ConfigCheckBox configCheckBox = new ConfigCheckBox(this.centerX + 125, this.centerY + iArr[0], mutableComponentLiteral, bool -> {
            String str2 = checkboxConfig.getValue() + "=" + (bool.booleanValue() ? "1" : "0");
            MolangOption.executeForm(this.animatableModel, buttonId, formIndex, checkboxConfig, bool ? 1 : 0, str2);
        }) {
            @Override
            public void extractContents(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick) {
                guiGraphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), -280804798);
                super.extractContents(guiGraphics, mouseX, mouseY, partialTick);
            }
        };
        configCheckBox.setStateTriggered(parsedValue > 0.0f);
        configCheckBox.setTooltip(tooltipCreate);
        return configCheckBox;
    }

    private float parseFloatValue(String str) throws NumberFormatException {
        float value;
        if ("null".equals(str)) {
            value = 0.0f;
        } else if (NumberUtils.isParsable(str)) {
            value = Float.parseFloat(str);
        } else if (BooleanUtils.toBooleanObject(str) != null) {
            value = BooleanUtils.toBoolean(str) ? 1.0f : 0.0f;
        } else {
            value = 0.0f;
        }
        return value;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // The radial controls overlay the unshaded world in classic mode.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick) {
        int scrolledMouseY;
        guiGraphics.centeredText(this.font, Component.translatable("gui.openysm_showcase.roulette.path", StringUtils.joinWith(" > ", navigationStack.stream().map((v0) -> {
            return v0.getLeft();
        }).toArray())), this.centerX + 195, this.centerY - 100, -1);
        if (maid != null) {
            guiGraphics.centeredText(this.font, getTitle(), centerX, Math.max(2, centerY - 114), 0xFFFFCC55);
        }
        renderRadialBackground(guiGraphics, mouseX, mouseY);
        renderRadialButtons(guiGraphics);
        renderPageInfo(guiGraphics);
        for (Renderable renderable : ((ScreenAccessor) this).openysm_showcase$getRenderables()) {
            if (!(renderable instanceof ISpecialWidget)) {
                renderable.extractRenderState(guiGraphics, mouseX, mouseY, partialTick);
            }
        }
        guiGraphics.enableScissor(0, this.centerY - 46, this.width, this.centerY + 110);
        if (mouseY < this.centerY - 46 || this.centerY + 110 < mouseY) {
            scrolledMouseY = -1000;
        } else {
            scrolledMouseY = mouseY + this.configScrollOffset;
        }
        guiGraphics.pose().pushMatrix();
        guiGraphics.pose().translate(0.0f, -this.configScrollOffset);
        for (Renderable renderable : ((ScreenAccessor) this).openysm_showcase$getRenderables()) {
            if (renderable instanceof ISpecialWidget) {
                renderable.extractRenderState(guiGraphics, mouseX, scrolledMouseY, partialTick);
            }
        }
        guiGraphics.pose().popMatrix();
        guiGraphics.disableScissor();
        renderHoverTooltip(guiGraphics, mouseX, mouseY);
    }

    private void renderHoverTooltip(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY) {
        if (-1 < this.hoveredIndex && this.hoveredIndex < this.currentProperties.size()) {
            String str = ModelMetadataPresenter.getLocalizedModelString(this.renderContext, "properties.extra_animation.%s.desc".formatted(this.currentProperties.getKeyAt(this.hoveredIndex)), StringPool.EMPTY);
            if (StringUtils.isNotBlank(str)) {
                guiGraphics.setTooltipForNextFrame(this.font, Component.literal(str), mouseX, mouseY);
            }
        }
    }

    private void executeExpression(String str, @Nullable Consumer<String> consumer) {
        try {
            this.animatableModel.executeExpression(ShowcaseModels.parseConfiguration(this.animatableModel, str), true, false, consumer);
        } catch (ParseException e) {
            OpenYsmShowcase.LOGGER.error(e);
        }
    }

    private void renderPageInfo(GuiGraphicsExtractor guiGraphics) {
        guiGraphics.fill(this.centerX + 157, this.centerY - 87, this.centerX + 238, this.centerY - 72, -822083584);
        guiGraphics.centeredText(this.font, String.format("%d/%d", this.currentNavEntry.getRight() + 1, ((this.currentProperties.size() - 1) / 8) + 1),
                this.centerX + 197, this.centerY - 83, 0xFF55FFFF);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (delta < 0.0d) {
            if (mouseX < this.centerX + 110) {
                nextPage();
                return true;
            }
            scrollConfigDown(20);
            return true;
        }
        if (delta <= 0.0d) {
            return false;
        }
        if (mouseX < this.centerX + 110) {
            previousPage();
            return true;
        }
        scrollConfigUp(20);
        return true;
    }

    private void previousPage() {
        this.currentNavEntry.setValue(Integer.valueOf(Math.max(0, this.currentNavEntry.getRight().intValue() - 1)));
    }

    private void nextPage() {
        if (this.currentProperties.size() > (this.currentNavEntry.getRight().intValue() + 1) * 8) {
            this.currentNavEntry.setValue(Integer.valueOf(this.currentNavEntry.getRight().intValue() + 1));
        }
    }

    private void scrollConfigUp(int i) {
        this.configScrollOffset = Math.max(0, this.configScrollOffset - i);
    }

    private void scrollConfigDown(int i) {
        this.configScrollOffset = Math.min(this.maxConfigScroll, this.configScrollOffset + i);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != 0) return false;
        if (maid != null && !maid.ensureValid()) return true;
        double mouseY = event.y();
        updateRadialHover(event.x(), mouseY);
        if (-1 < this.hoveredIndex && this.hoveredIndex < this.currentProperties.size()) {
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            String str = this.currentProperties.getKeyAt(this.hoveredIndex);
            if (RETURN_KEY.equals(str)) {
                navigateBack();
            } else if (str.startsWith(SUBMENU_PREFIX)) {
                navigateToSubmenu(str);
            } else {
                playAnimation(str);
            }
            return true;
        } else if (-1 < this.hoveredConfigIndex && this.hoveredConfigIndex < this.currentProperties.size()) {
            String str2 = this.currentProperties.getValueAt(this.hoveredConfigIndex);
            String group = str2.substring(SUBMENU_PREFIX.length());
            if (this.renderGroups.containsKey(group)) {
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
                if (GeneralConfig.ROULETTE_SETTINGS_MODE.get() == GeneralConfig.RouletteSettingsMode.CLASSIC) {
                    showConfigGroup(group);
                } else {
                    if (maid != null) maid.openSettings(this, group);
                    else Minecraft.getInstance().gui.setScreen(new ModelSettingsScreen(this.renderContext, this.animatableModel, this, group));
                }
                return true;
            }
        }
        for (GuiEventListener listener : children()) {
            MouseButtonEvent translated = event;
            if (listener instanceof ISpecialWidget) {
                if (mouseY < this.centerY - 46 || mouseY >= this.centerY + 110) continue;
                translated = scrolledEvent(event);
            }
            if (listener.mouseClicked(translated, doubleClick)) {
                setFocused(listener);
                setDragging(true);
                return true;
            }
        }
        return false;
    }

    private MouseButtonEvent scrolledEvent(MouseButtonEvent event) {
        return new MouseButtonEvent(event.x(), event.y() + configScrollOffset, event.buttonInfo());
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (maid != null && !maid.ensureValid()) return true;
        return super.mouseDragged(getFocused() instanceof ISpecialWidget ? scrolledEvent(event) : event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (maid != null && !maid.ensureValid()) return true;
        return super.mouseReleased(getFocused() instanceof ISpecialWidget ? scrolledEvent(event) : event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (maid == null && KeyMappingFactory.isActiveAndMatches(AnimationRouletteKey.KEY_ROULETTE, event)) {
            onClose();
            return true;
        }
        if (maid != null && !maid.ensureValid()) return true;
        return super.keyPressed(event);
    }

    private void showConfigGroup(String str) {
        this.currentConfigGroup = this.renderGroups.get(str);
        this.configScrollOffset = 0;
        this.maxConfigScroll = 0;
        init();
    }

    private void playAnimation(String str) {
        if (maid != null) {
            maid.play(str);
            return;
        }
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        boolean handled = this.animatableModel.getEntity() == localPlayer && ShowcaseModels.playSelectedAction(str);
        if (!handled && YSMChannelClientImpl.isClientConnected()) {
            Pair<String, Integer> pairPeekLast = navigationStack.peekLast();
            String str2 = StringPool.EMPTY;
            if (pairPeekLast != null && StringUtils.isNotBlank(pairPeekLast.getLeft())) {
                str2 = pairPeekLast.getLeft();
            }
            Entity entity = this.animatableModel.getEntity();
            if (entity instanceof Player) {
                YSMChannelClientImpl.sendToServer(new C2SPlayAnimationPacket(this.hoveredIndex, str2));
            } else {
                YSMChannelClientImpl.sendToServer(new C2SPlayAnimationPacket(this.hoveredIndex, str2, entity.getId()));
            }
        } else if (!handled && localPlayer != null) {
            PlayerCapability.get(localPlayer).ifPresent(cap -> {
                cap.requestModelSwitch(str);
            });
        }
        if (localPlayer != null && GeneralConfig.PRINT_ANIMATION_ROULETTE_MSG.get().booleanValue()) {
            localPlayer.sendSystemMessage(Component.translatable("message.openysm_showcase.model.animation_roulette.play", str));
        }
        Minecraft.getInstance().gui.setScreen(null);
    }

    private void navigateToSubmenu(String str) {
        if (navigationStack.size() > 5) {
            LocalPlayer localPlayer = Minecraft.getInstance().player;
            if (localPlayer != null) {
                localPlayer.sendSystemMessage(Component.translatable("gui.openysm_showcase.roulette.too_long"));
                return;
            }
            return;
        }
        String strSubstring = str.substring(SUBMENU_PREFIX.length());
        if (this.textProperties.get(strSubstring) != null) {
            navigationStack.addLast(MutablePair.of(strSubstring, 0));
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
        Minecraft.getInstance().gui.setScreen(new AnimationRouletteScreen(renderGroups, textProperties, renderContext,
                animatableModel, navigationStack, maid));
    }

    public static void setInitialSubmenu(String str) {
        playerNavigation.clear();
        playerNavigation.addLast(MutablePair.of(StringPool.EMPTY, 0));
        playerNavigation.addLast(MutablePair.of(str, 0));
    }

    public boolean isPauseScreen() {
        return false;
    }

    private void renderRadialButtons(GuiGraphicsExtractor guiGraphics) {
        float angle = 0.3926991f;
        int size = this.currentProperties.size() - (this.currentNavEntry.getRight().intValue() * 8);
        for (int i = 0; i < Math.min(8, size); i++) {
            int iIntValue = i + (this.currentNavEntry.getRight().intValue() * 8);
            int iCos = (int) (this.centerX + (65 * Mth.cos(angle)));
            float fSin = this.centerY + (65 * Mth.sin(angle));
            Objects.requireNonNull(this.font);
            int labelY = (int) (fSin - (9.0f / 2.0f));
            String str = this.currentProperties.getValueAt(iIntValue);
            boolean zStartsWith = this.currentProperties.getKeyAt(iIntValue).startsWith(SUBMENU_PREFIX);
            if (str.startsWith(SUBMENU_PREFIX)) {
                String strSubstring = str.substring(SUBMENU_PREFIX.length());
                if (this.renderGroups.containsKey(strSubstring)) {
                    str = this.renderGroups.get(strSubstring).getName();
                    int iCos2 = (int) (this.centerX + (35 * Mth.cos(angle)));
                    float fSin2 = this.centerY + (35 * Mth.sin(angle));
                    Objects.requireNonNull(this.font);
                    guiGraphics.centeredText(this.font, Component.literal("⚙").withStyle(ChatFormatting.BOLD, ChatFormatting.GOLD), iCos2, (int) (fSin2 - (9.0f / 2.0f)), 0xFFFFFFFF);
                }
            }
            if (StringUtils.isNoneBlank(str)) {
                renderWrappedLabel(guiGraphics, Component.literal(ModelMetadataPresenter.getLocalizedModelString(this.renderContext, "properties.extra_animation.%s".formatted(this.currentProperties.getKeyAt(iIntValue)), str)), iCos, labelY, zStartsWith);
            } else {
                guiGraphics.centeredText(this.font, Component.literal(ModelMetadataPresenter.getLocalizedModelString(this.renderContext, "properties.extra_animation.%s".formatted(this.currentProperties.getKeyAt(iIntValue)), String.valueOf(iIntValue))), iCos, labelY - 8, 0xFFF3EFE0);
            }
            if (maid == null && this.currentNavEntry.getRight().intValue() == 0 && navigationStack.size() == 1) {
                renderKeyBindings(guiGraphics, iIntValue, iCos, labelY);
            }
            angle += 0.7853982f;
        }
    }

    private void renderKeyBindings(GuiGraphicsExtractor guiGraphics, int slotIndex, int x, int y) {
        MutableComponent mutableComponentWithStyle = Component.literal("[ ").withStyle(ChatFormatting.YELLOW);
        KeyMapping keyMapping = ExtraAnimationKey.KEY_MAPPINGS.get(slotIndex);
        if (keyMapping.isUnbound()) {
            mutableComponentWithStyle.append(Component.translatable("key.openysm_showcase.extra_animation.none"));
        } else {
            mutableComponentWithStyle.append(keyMapping.getTranslatedKeyMessage());
        }
        mutableComponentWithStyle.append(" ]");
        guiGraphics.centeredText(this.font, mutableComponentWithStyle, x, y + 4, 0xFFF3EFE0);
    }

    private void renderWrappedLabel(GuiGraphicsExtractor guiGraphics, MutableComponent mutableComponent, int x, int y, boolean isSubmenu) {
        Objects.requireNonNull(this.font);
        if (isSubmenu) {
            mutableComponent = mutableComponent.withStyle(ChatFormatting.RED);
        }
        List<FormattedCharSequence> lines = this.font.split(mutableComponent, 50);
        int lineY = (y - (lines.size() * 9)) + 2;
        if (maid != null || this.currentNavEntry.getRight().intValue() != 0 || navigationStack.size() > 1) {
            lineY += 9;
        }
        for (FormattedCharSequence line : lines) {
            guiGraphics.text(this.font, line, x - this.font.width(line) / 2, lineY, 0xFFF3EFE0, true);
            lineY += 9;
        }
    }

    private void updateRadialHover(double mouseX, double mouseY) {
        hoveredIndex = -1;
        hoveredConfigIndex = -1;
        double dx = mouseX - centerX, dy = mouseY - centerY;
        double angle = Math.atan2(dy, dx);
        if (angle < 0.0) angle += Pie.tau;
        double radius = Math.hypot(dx, dy);
        int pageStart = currentNavEntry.getRight() * 8;
        for (int i = 0; i < 8 && pageStart + i < currentProperties.size(); ++i) {
            float start = Pie.tau / 8 * i + 0.034906585f;
            float end = Pie.tau / 8 * (i + 1) - 0.034906585f;
            if (angle <= start || angle >= end) continue;
            if (50.0 < radius && radius < 100.0) hoveredIndex = pageStart + i;
            if (20.0 < radius && radius < 50.0 && currentProperties.getValueAt(pageStart + i).startsWith(SUBMENU_PREFIX)) {
                hoveredConfigIndex = pageStart + i;
            }
            break;
        }
    }

    private void renderRadialBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        updateRadialHover(mouseX, mouseY);
        int pageStart = currentNavEntry.getRight() * 8;
        for (int i = 0; i < 8 && pageStart + i < currentProperties.size(); ++i) {
            int index = pageStart + i;
            float start = Pie.tau / 8 * i + 0.034906585f;
            float end = Pie.tau / 8 * (i + 1) - 0.034906585f;
            boolean hovered = index == hoveredIndex;
            boolean settings = currentProperties.getValueAt(index).startsWith(SUBMENU_PREFIX);
            if (settings) {
                boolean gear = index == hoveredConfigIndex;
                Pie.draw(graphics, centerX, centerY, 50.0f, hovered ? 115.0f : 105.0f, start, end,
                        hovered ? -251678464 : -1879048192);
                Pie.draw(graphics, centerX, centerY, gear ? 15.0f : 25.0f, 50.0f, start, end,
                        gear ? -268382465 : 1879101183);
            } else {
                Pie.draw(graphics, centerX, centerY, 25.0f, hovered ? 115.0f : 105.0f, start, end,
                        hovered ? -251678464 : -1879048192);
            }
        }
    }
}
