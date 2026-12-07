package org.openysm.showcase.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerSkin;
import org.lwjgl.glfw.GLFW;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;

import java.util.Map;

import static org.openysm.showcase.client.gui.ShowcaseModeScreen.text;

/** The screen owns the dummy and borrows model resources from the catalog or inspection. */
final class AdminLookPreview extends AbstractWidget {
    private PlayerPreviewEntity avatar;
    private ModelAssembly assembly;
    private Map<String, Float> appliedValues = Map.of();
    private Component feedback = text("admin.preview_select");
    private boolean dragging;
    private float yaw;
    private float pitch;
    private float zoom;

    AdminLookPreview() {
        super(0, 0, 1, 1, text("admin.preview_title"));
        clear();
    }

    void clear() {
        showMessage(text("admin.preview_select"));
        resetView();
    }

    void showMessage(Component message) {
        releaseAvatar();
        active = false;
        dragging = false;
        feedback = message;
        setTooltip(null);
    }

    Component feedback() {
        return feedback;
    }

    void showAvatar(PlayerSkin skin, String model, String texture, ModelAssembly nextAssembly,
                    Map<String, Float> values, Component note) {
        var level = Minecraft.getInstance().level;
        if (level == null) {
            showMessage(text("admin.preview_unavailable"));
            return;
        }
        boolean initialized = avatar != null && avatar.getEntity().level() == level;
        if (!initialized) {
            releaseAvatar();
            avatar = new PlayerPreviewEntity();
        }
        avatar.setPreviewSkin(skin);
        if (nextAssembly != assembly) {
            avatar.resetModel();
            appliedValues = Map.of();
            assembly = nextAssembly;
            if (assembly != null) {
                avatar.initTransientWithTexture(model, assembly, texture);
                avatar.getAnimationStateMachine().setCurrentAnimation(
                        assembly.getModelData().getModelProperties().getPreviewAnimation());
            }
        } else if (assembly != null) {
            if (!avatar.isModelReady()) avatar.initTransientWithTexture(model, assembly, texture);
            else if (!texture.equals(avatar.currentTextureName)) avatar.setCurrentTexture(texture);
        }
        if (assembly != null && !values.equals(appliedValues)) {
            avatar.setShowcaseValues(values);
            appliedValues = values;
        }
        boolean wasActive = active;
        active = assembly == null || avatar.isModelReady();
        feedback = active ? note : text("admin.preview_loading");
        if (active != wasActive) setTooltip(active ? Tooltip.create(text("admin.preview_controls")) : null);
    }

    private void releaseAvatar() {
        if (avatar != null) avatar.resetModel();
        avatar = null;
        assembly = null;
        appliedValues = Map.of();
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int left = getX();
        int top = getY();
        int right = getRight();
        int bottom = getBottom();
        graphics.fill(left, top, right, bottom, 0xDF181A20);
        graphics.outline(left, top, right, bottom, isFocused() && active ? 0xFFA7D5FF : 0xFF444955);
        if (active && avatar != null) {
            var lines = font.split(feedback, Math.max(1, getWidth() - 8));
            int labelLines = Math.min(2, lines.size());
            int modelBottom = bottom - 2 - labelLines * (font.lineHeight + 1);
            float scale = Math.min(modelBottom - top, getWidth()) * 0.46F * zoom;
            ModelPreviewRenderer.submitAdminPreview(graphics, left + 2, top + 2, right - 2, modelBottom,
                    avatar, assembly != null, scale, yaw, pitch, partialTick);
            for (int i = 0; i < labelLines; i++) {
                graphics.centeredText(font, lines.get(i), left + getWidth() / 2,
                        modelBottom + 2 + i * (font.lineHeight + 1), 0xFFE5E5E5);
            }
        } else {
            var lines = font.split(feedback, Math.max(1, getWidth() - 8));
            int y = top + 8;
            for (var line : lines) {
                if (y + font.lineHeight > bottom - 23) break;
                graphics.centeredText(font, line, left + getWidth() / 2, y, 0xFFE5E5E5);
                y += font.lineHeight + 1;
            }
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, getMessage());
        if (!feedback.getString().isEmpty()) output.add(NarratedElementType.HINT, feedback);
        if (active) output.add(NarratedElementType.USAGE, text("admin.preview_controls"));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT || !isMouseOver(event.x(), event.y())) return false;
        if (doubleClick) resetView();
        dragging = true;
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!dragging || event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        dragging = false;
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (!dragging || !active || event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        rotate((float) dragX * 1.5F, (float) dragY);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (delta == 0 || !isMouseOver(mouseX, mouseY)) return false;
        changeZoom(delta);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!active || !isFocused()) return false;
        switch (event.key()) {
            case GLFW.GLFW_KEY_LEFT -> rotate(-12.0F, 0.0F);
            case GLFW.GLFW_KEY_RIGHT -> rotate(12.0F, 0.0F);
            case GLFW.GLFW_KEY_UP -> rotate(0.0F, -8.0F);
            case GLFW.GLFW_KEY_DOWN -> rotate(0.0F, 8.0F);
            case GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_KP_ADD -> changeZoom(1);
            case GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> changeZoom(-1);
            case GLFW.GLFW_KEY_HOME -> resetView();
            default -> { return false; }
        }
        return true;
    }

    private void rotate(float dragX, float dragY) {
        yaw = Mth.wrapDegrees(yaw + dragX);
        pitch = Mth.clamp(pitch + dragY, -55.0F, 55.0F);
    }

    private void changeZoom(double amount) {
        zoom = (float) Mth.clamp(zoom * Math.pow(1.15, amount), 0.35, 2.2);
    }

    private void resetView() {
        yaw = -165.0F;
        pitch = -6.0F;
        zoom = 1.0F;
    }
}
