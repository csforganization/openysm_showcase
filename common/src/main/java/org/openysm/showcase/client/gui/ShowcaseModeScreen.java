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
    private final EnumMap<Mode, Button> modeButtons = new EnumMap<>(Mode.class);
    private Button manageButton;
    private int panelWidth;
    private int statusY;
    private boolean publicAvailable;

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

    static boolean canManage() {
        Policy policy = ShowcaseClient.policy();
        return ShowcaseClient.available() && policy != null && policy.operator();
    }

    private static String modeKey(Mode mode) {
        return "mode." + mode.name().toLowerCase(Locale.ROOT);
    }

    @Override
    protected void init() {
        modeButtons.clear();
        panelWidth = Math.min(370, Math.max(1, width - 2 * MARGIN));
        int left = (width - panelWidth) / 2;
        int rowHeight = Math.clamp((height - 88) / 4, 12, 20);
        int y = 36;
        publicAvailable = ShowcaseClient.available();
        for (Mode mode : Mode.values()) {
            Button button = addRenderableWidget(Button.builder(text(modeKey(mode)), ignored -> select(mode))
                    .bounds(left, y, panelWidth, rowHeight).tooltip(modeTooltip(mode, publicAvailable)).build());
            modeButtons.put(mode, button);
            y += rowHeight + 4;
        }
        statusY = y + 3;

        int buttonWidth = Math.max(1, (panelWidth - 4) / 2);
        int footerY = height - rowHeight - MARGIN;
        manageButton = addRenderableWidget(Button.builder(text("admin.title"), ignored -> {
            if (canManage()) minecraft.gui.setScreen(new ShowcaseAdminScreen(this));
        }).bounds(left, footerY, buttonWidth, rowHeight).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, ignored -> onClose())
                .bounds(left + buttonWidth + 4, footerY, buttonWidth, rowHeight).build());
        updateControls();
    }

    @Override
    public void tick() {
        updateControls();
    }

    private void updateControls() {
        Mode current = ShowcaseClient.mode();
        boolean available = ShowcaseClient.available();
        for (var entry : modeButtons.entrySet()) {
            Mode mode = entry.getKey();
            Button button = entry.getValue();
            button.active = mode != current && (mode != Mode.PUBLIC || available);
            if (mode == Mode.PUBLIC && publicAvailable != available) button.setTooltip(modeTooltip(mode, available));
        }
        publicAvailable = available;
        manageButton.visible = canManage();
        manageButton.active = manageButton.visible;
    }

    private static Tooltip modeTooltip(Mode mode, boolean available) {
        return Tooltip.create(mode == Mode.PUBLIC && !available ? text("status.unavailable") : text(modeKey(mode) + ".description"));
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
        int bottom = manageButton.getY() - 4;
        Policy policy = ShowcaseClient.policy();
        String currentStatus = ShowcaseClient.status();
        if (currentStatus != null && !currentStatus.isBlank()
                && !"unavailable".equals(currentStatus)) {
            y = drawBody(graphics, status(currentStatus), left, y, bottom);
        }
        if (ShowcaseClient.available() && policy != null) {
            if (!policy.limits().uploads()) y = drawBody(graphics, text("mode.default_only"), left, y, bottom);
            drawBody(graphics, text("mode.server_default", policy.defaultModel(), policy.defaultTexture()), left, y, bottom);
        } else {
            drawBody(graphics, text("status.unavailable"), left, y, bottom);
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
