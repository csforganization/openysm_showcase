package org.openysm.showcase.client.gui;

import com.electronwill.nightconfig.core.io.WritingException;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.renderer.ExtraPlayerOverlay;
import org.openysm.showcase.config.ExtraPlayerRenderConfig;
import org.openysm.showcase.config.ExtraPlayerRenderConfig.Placement;
import org.openysm.showcase.config.ExtraPlayerRenderConfig.Settings;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

public class ExtraPlayerRenderScreen extends Screen {
    private static final String TEXT = "gui.openysm_showcase.extra_player_render.";
    static final Component HUD_TITLE = Component.translatable(TEXT + "title");
    private static final Component DRAG_HINT = Component.translatable(TEXT + "drag_hint");
    private static final Component SAVE_FAILED = Component.translatable(TEXT + "save_failed");
    private static final int GAP = 4;

    @Nullable
    private final Screen parent;
    private boolean shown;
    private int playerX;
    private int playerY;
    private double scale;
    private double yaw;

    private boolean moving;
    private boolean rotating;
    private double grabX;
    private double grabY;
    private boolean saveFailed;

    private int panelLeft;
    private int panelTop;
    private int panelWidth;
    private int rowHeight;
    private CycleButton<Boolean> visibilityButton;
    private DraftSlider scaleSlider;
    private DraftSlider rotationSlider;
    private Button resetButton;
    private Button saveButton;
    private Button cancelButton;

    public ExtraPlayerRenderScreen() {
        this(Minecraft.getInstance().gui.screen());
    }

    public ExtraPlayerRenderScreen(@Nullable Screen parent) {
        super(HUD_TITLE);
        this.parent = parent;
        readDraft(ExtraPlayerRenderConfig.read());
    }

    private void readDraft(Settings settings) {
        shown = settings.shown();
        playerX = settings.x();
        playerY = settings.y();
        scale = settings.scale();
        yaw = ExtraPlayerRenderConfig.normalizeYaw(settings.yaw());
    }

    @Override
    protected void init() {
        moving = false;
        rotating = false;

        panelWidth = Math.min(410, Math.max(1, width - GAP * 2));
        panelLeft = (width - panelWidth) / 2;
        rowHeight = Math.clamp((height - GAP * 5) / 3, 1, 20);
        int contentWidth = Math.max(1, panelWidth - GAP * 2);
        int left = panelLeft + GAP;
        int showWidth = Math.min(contentWidth, Math.max(128, contentWidth / 2));
        int sliderWidth = Math.max(1, (contentWidth - GAP) / 2);
        int actionWidth = Math.max(1, (contentWidth - GAP * 2) / 3);

        visibilityButton = addRenderableWidget(CycleButton.onOffBuilder(shown)
                .withTooltip(value -> Tooltip.create(DRAG_HINT))
                .create(left, 0, showWidth, rowHeight, Component.translatable(TEXT + "show"),
                        (button, value) -> shown = value));
        scaleSlider = addRenderableWidget(new DraftSlider(left, sliderWidth, false));
        rotationSlider = addRenderableWidget(new DraftSlider(left + sliderWidth + GAP, sliderWidth, true));
        resetButton = addRenderableWidget(Button.builder(Component.translatable("controls.reset"), button -> resetDraft())
                .bounds(left, 0, actionWidth, rowHeight).build());
        saveButton = addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.config.save"), button -> saveDraft())
                .bounds(left + actionWidth + GAP, 0, actionWidth, rowHeight).build());
        cancelButton = addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.config.cancel"), button -> onClose())
                .bounds(left + 2 * (actionWidth + GAP), 0, actionWidth, rowHeight).build());
        positionControls();
    }

    private int panelHeight() {
        return 3 * rowHeight + 4 * GAP;
    }

    private void positionControls() {
        // Dock away from the preview after each drag, keeping the controls still while dragging.
        Placement placement = placement();
        boolean previewAboveMiddle = placement.y() + placement.scale() <= height / 2.0;
        panelTop = previewAboveMiddle ? Math.max(0, height - panelHeight() - GAP) : GAP;
        visibilityButton.setY(panelTop + GAP);
        scaleSlider.setY(panelTop + rowHeight + 2 * GAP);
        rotationSlider.setY(scaleSlider.getY());
        resetButton.setY(panelTop + 2 * rowHeight + 3 * GAP);
        saveButton.setY(resetButton.getY());
        cancelButton.setY(resetButton.getY());
    }

    private Placement placement() {
        return ExtraPlayerRenderConfig.clampPlacement(playerX, playerY, scale, width, height);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // Keep the world visible for paper-doll placement.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        Placement placement = placement();
        int boxWidth = placement.right() - placement.x();
        int boxHeight = placement.bottom() - placement.y();
        if (boxWidth > 0 && boxHeight > 0) {
            graphics.fill(placement.x(), placement.y(), placement.right(), placement.bottom(), 0x36000000);
            graphics.outline(placement.x(), placement.y(), boxWidth, boxHeight,
                    moving || placement.contains(mouseX, mouseY) ? 0xFFFFFFFF : 0xBBFFFFFF);
            if (shown && minecraft.player != null) {
                ExtraPlayerOverlay.submitPreview(graphics, minecraft.player, placement, yaw, partialTick);
            }
        }

        graphics.nextStratum();
        graphics.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + panelHeight(), 0xD01A1B20);
        int hintLeft = visibilityButton.getX() + visibilityButton.getWidth() + GAP;
        int hintWidth = panelLeft + panelWidth - GAP - hintLeft;
        Component hint = saveFailed ? SAVE_FAILED : DRAG_HINT;
        int hintX = saveFailed ? panelLeft + GAP : hintLeft;
        int hintY = saveFailed
                ? (panelTop == GAP ? panelTop + panelHeight() + GAP : Math.max(0, panelTop - font.lineHeight - GAP))
                : visibilityButton.getY() + (rowHeight - font.lineHeight) / 2;
        if (saveFailed || font.width(hint) <= hintWidth) {
            graphics.text(font, hint, hintX, hintY, saveFailed ? 0xFFFFA0A0 : 0xFFEEEEEE);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;

        Placement placement = placement();
        if (!placement.contains(event.x(), event.y())) return false;
        if (event.button() == 0) {
            moving = true;
            grabX = event.x() - placement.x();
            grabY = event.y() - placement.y();
        } else if (event.button() == 1) {
            rotating = true;
        } else {
            return false;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (event.button() == 0 && moving) {
            Placement placed = ExtraPlayerRenderConfig.clampPlacement((int) Math.round(event.x() - grabX),
                    (int) Math.round(event.y() - grabY), scale, width, height);
            playerX = placed.x();
            playerY = placed.y();
            return true;
        }
        if (event.button() == 1 && rotating) {
            yaw = ExtraPlayerRenderConfig.normalizeYaw(yaw + dragX * 2.0);
            rotationSlider.sync();
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0 && moving) {
            moving = false;
            positionControls();
            return true;
        }
        if (event.button() == 1 && rotating) {
            rotating = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_R && event.hasAltDown()) {
            resetDraft();
            return true;
        }
        return super.keyPressed(event);
    }

    private void resetDraft() {
        readDraft(ExtraPlayerRenderConfig.DEFAULTS);
        visibilityButton.setValue(shown);
        scaleSlider.sync();
        rotationSlider.sync();
        saveFailed = false;
        positionControls();
    }

    private void saveDraft() {
        try {
            ExtraPlayerRenderConfig.save(new Settings(shown, playerX, playerY, scale, yaw));
        } catch (WritingException exception) {
            OpenYsmShowcase.LOGGER.warn("Could not save player HUD settings", exception);
            saveFailed = true;
            return;
        }
        onClose();
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    private final class DraftSlider extends AbstractSliderButton {
        private final boolean rotation;
        private final double min;
        private final double max;

        private DraftSlider(int x, int width, boolean rotation) {
            super(x, 0, width, rowHeight, Component.empty(), 0.0);
            this.rotation = rotation;
            this.min = rotation ? 0.0 : ExtraPlayerRenderConfig.MIN_SCALE;
            this.max = rotation ? 360.0 : Math.max(min, ExtraPlayerRenderConfig.maxVisibleScale(
                    ExtraPlayerRenderScreen.this.width, ExtraPlayerRenderScreen.this.height));
            this.active = max > min && width > 8;
            sync();
        }

        private void sync() {
            double draft = rotation ? yaw : placement().scale();
            value = max > min ? Math.clamp((draft - min) / (max - min), 0.0, 1.0) : 0.0;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            double draft = rotation ? yaw : placement().scale();
            setMessage(Component.translatable(TEXT + (rotation ? "rotation" : "scale"), Math.round(draft)));
        }

        @Override
        protected void applyValue() {
            double draft = min + value * (max - min);
            if (rotation) yaw = draft;
            else scale = draft;
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (active && (event.isLeft() || event.isRight())) {
                double step = rotation ? 5.0 : 1.0;
                setValue(value + (event.isLeft() ? -step : step) / (max - min));
                return true;
            }
            return super.keyPressed(event);
        }
    }
}
