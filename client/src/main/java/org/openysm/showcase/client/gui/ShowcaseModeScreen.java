package org.openysm.showcase.client.gui;

import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.LookProtocol.Policy;
import org.openysm.showcase.publication.client.ShowcaseClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Locale;

public final class ShowcaseModeScreen extends Screen {
    private static final String PREFIX = "gui.openysm_showcase.showcase.";
    private static final int MARGIN = 12;
    private final Screen parent;
    private final EnumMap<Mode, ModeButton> modeButtons = new EnumMap<>(Mode.class);
    private int panelWidth;
    private int statusY;
    private int footerY;
    private String connectionStatus;

    public ShowcaseModeScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }

    static Component status(@Nullable String code) {
        if (code == null || code.isBlank()) return Component.empty();
        if (!code.matches("[a-z0-9_]+")) return text("status.unknown");
        return Component.translatableWithFallback(PREFIX + "status." + code,
                text("status.unknown_code", code).getString());
    }

    public static boolean canManage() {
        Policy policy = ShowcaseClient.policy();
        return policy != null && policy.operator();
    }

    static String modeKey(Mode mode) {
        return "mode." + mode.name().toLowerCase(Locale.ROOT);
    }

    @Override
    protected void init() {
        modeButtons.clear();
        panelWidth = Math.min(370, Math.max(1, width - 2 * MARGIN));
        int left = (width - panelWidth) / 2;
        int rowHeight = Math.clamp((height - 88) / 4, 12, 20);
        int y = 36;
        connectionStatus = ShowcaseClient.connectionStatus();
        for (Mode mode : Mode.values()) {
            ModeButton button = addRenderableWidget(new ModeButton(left, y, panelWidth, rowHeight,
                    text(modeKey(mode)), ignored -> select(mode)));
            button.setTooltip(modeTooltip(mode, connectionStatus));
            modeButtons.put(mode, button);
            y += rowHeight + 4;
        }
        statusY = y + 3;

        footerY = height - rowHeight - MARGIN;
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, ignored -> onClose())
                .bounds(left, footerY, panelWidth, rowHeight).build());
        updateControls();
    }

    @Override
    public void tick() {
        updateControls();
    }

    private void updateControls() {
        Mode current = ShowcaseClient.mode();
        String nextStatus = ShowcaseClient.connectionStatus();
        for (var entry : modeButtons.entrySet()) {
            Mode mode = entry.getKey();
            ModeButton button = entry.getValue();
            button.setSelected(mode == current);
            boolean canStayLocal = mode == Mode.LOCAL && ShowcaseClient.isRestoringAppearance();
            button.active = (mode != current || canStayLocal || ShowcaseClient.inheritsDefaultMode())
                    && (mode != Mode.PUBLIC || nextStatus.isEmpty());
            if (mode == Mode.PUBLIC && !connectionStatus.equals(nextStatus)) button.setTooltip(modeTooltip(mode, nextStatus));
        }
        connectionStatus = nextStatus;
    }

    /** A persistent selection layer on a native button, independent of hover and activation. */
    public static final class ModeButton extends Button.Plain {
        private static final int ACCENT = 0xFF9FE4FF;
        private final Component label;
        private boolean selected;

        public ModeButton(int x, int y, int width, int height, Component title, Button.OnPress onPress) {
            super(x, y, width, height, title, onPress, DEFAULT_NARRATION);
            this.label = title;
        }

        public boolean selected() {
            return selected;
        }

        public void setSelected(boolean selected) {
            if (this.selected == selected) return;
            this.selected = selected;
            setMessage(selected ? label.copy().withColor(ACCENT & 0xFFFFFF) : label);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            super.extractContents(graphics, mouseX, mouseY, partialTick);
            if (!selected) return;
            graphics.outline(getX() + 1, getY() + 1, getWidth() - 2, getHeight() - 2, ACCENT);
            // A check in the left inset keeps the centered label in the same place in both states.
            int x = getX() + 5;
            int y = getY() + (getHeight() - 5) / 2;
            graphics.fill(x, y + 2, x + 1, y + 3, ACCENT);
            graphics.fill(x + 1, y + 3, x + 2, y + 4, ACCENT);
            graphics.fill(x + 2, y + 2, x + 3, y + 3, ACCENT);
            graphics.fill(x + 3, y + 1, x + 4, y + 2, ACCENT);
            graphics.fill(x + 4, y, x + 5, y + 1, ACCENT);
        }

        @Override
        protected MutableComponent createNarrationMessage() {
            return selected ? wrapDefaultNarrationMessage(text("mode.selected", label)) : super.createNarrationMessage();
        }
    }

    private static Tooltip modeTooltip(Mode mode, String connectionStatus) {
        return Tooltip.create(mode == Mode.PUBLIC && !connectionStatus.isEmpty()
                ? status(connectionStatus) : text(modeKey(mode) + ".description"));
    }

    private void select(Mode mode) {
        if (mode != Mode.PUBLIC) {
            ShowcaseClient.setMode(mode);
            updateControls();
            return;
        }
        if (!ShowcaseClient.available()) return;
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && ShowcaseClient.available()) ShowcaseClient.setMode(mode);
            minecraft.gui.setScreen(this);
        }, text("public.confirm"), text("public.privacy"), text("mode.public"), CommonComponents.GUI_CANCEL));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(font, title, width / 2, 9, 0xFFFFFFFF);
        var effectiveMode = ShowcaseClient.isLocalVanilla() ? Mode.VANILLA : ShowcaseClient.mode();
        var effectiveLabel = ShowcaseClient.isServerForced() && effectiveMode != Mode.VANILLA
                ? text("mode.forced") : text(modeKey(effectiveMode));
        graphics.centeredText(font, text("mode.current", effectiveLabel), width / 2, 23, 0xFFE5E5E5);
        int left = (width - panelWidth) / 2;
        int y = statusY;
        int bottom = footerY - 4;
        Policy policy = ShowcaseClient.policy();
        String currentStatus = ShowcaseClient.status();
        if (currentStatus != null && !currentStatus.isBlank()) {
            y = drawBody(graphics, status(currentStatus), left, y, bottom);
        }
        String compatibility = ShowcaseClient.compatibilityStatus();
        if (!compatibility.isEmpty()) y = drawBody(graphics, status(compatibility), left, y, bottom);
        if (policy != null) {
            drawBody(graphics, text("mode.server_default", policy.defaultModel(), policy.defaultTexture()), left, y, bottom);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private int drawBody(GuiGraphicsExtractor graphics, Component component, int x, int y, int bottom) {
        for (var line : font.split(component, panelWidth)) {
            if (y + font.lineHeight > bottom) break;
            graphics.text(font, line, x, y, 0xFFE5E5E5);
            y += font.lineHeight + 1;
        }
        return y + 3;
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
