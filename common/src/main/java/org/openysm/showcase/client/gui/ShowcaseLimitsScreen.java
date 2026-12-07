package org.openysm.showcase.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.openysm.showcase.publication.LookProtocol.Limits;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static org.openysm.showcase.client.gui.ShowcaseModeScreen.canManage;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.status;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.text;
import static org.openysm.showcase.publication.LookProtocol.BYTES_PER_MB;

final class ShowcaseLimitsScreen extends Screen {
    private static final BigDecimal MB = BigDecimal.valueOf(BYTES_PER_MB);
    private final Screen parent;
    private final int page;
    private Limits saved;
    private String input;
    private EditBox field;
    private Button saveButton;
    private long deadline;
    private long activeRequestId;
    private String message = "";
    private int left;
    private int panelWidth;

    ShowcaseLimitsScreen(Screen parent, int page, Limits limits) {
        super(text("limits.title"));
        this.parent = parent;
        this.page = page;
        saved = limits;
        input = BigDecimal.valueOf(limits.maxPacked()).divide(MB).stripTrailingZeros().toPlainString();
    }

    @Override
    protected void init() {
        panelWidth = Math.min(272, Math.max(1, width - 20));
        left = (width - panelWidth) / 2;
        field = new EditBox(font, left, 42, panelWidth, 20, text("limits.size"));
        field.setMaxLength(24);
        field.setValue(input);
        field.setResponder(value -> {
            input = value;
            if (deadline == 0) message = "";
            updateControls();
        });
        addRenderableWidget(field);
        int buttonWidth = (panelWidth - 4) / 2;
        int bottom = height - 26;
        saveButton = addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.config.save"), b -> save())
                .bounds(left, bottom, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(left + buttonWidth + 4, bottom, buttonWidth, 20).build());
        updateControls();
    }

    @Override
    public void tick() {
        if (!canManage()) {
            ShowcaseClient.abandonManagerRequest(activeRequestId);
            activeRequestId = 0;
            deadline = 0;
            message = "denied";
        } else if (deadline != 0) {
            var reply = ShowcaseClient.manager();
            if (reply != null && reply.requestId() == activeRequestId) {
                activeRequestId = 0;
                deadline = 0;
                message = reply.status();
                if ("updated".equals(message)) saved = reply.limits();
            } else if (System.nanoTime() - deadline >= 0) {
                ShowcaseClient.abandonManagerRequest(activeRequestId);
                activeRequestId = 0;
                deadline = 0;
                message = "request_timeout";
            }
        }
        updateControls();
    }

    private void updateControls() {
        boolean editable = canManage() && deadline == 0;
        field.setEditable(editable);
        var requested = readLimit();
        saveButton.active = editable && requested != null && !saved.equals(requested);
    }

    private Limits readLimit() {
        if (!input.matches("[0-9]+(?:\\.[0-9]*)?")) return null;
        try {
            var bytes = new BigDecimal(input).multiply(MB);
            var limit = new Limits(bytes.setScale(0, RoundingMode.HALF_UP).intValueExact());
            return limit.valid() ? limit : null;
        } catch (ArithmeticException ignored) {
            return null;
        }
    }

    private void save() {
        if (!canManage() || deadline != 0) return;
        var requested = readLimit();
        if (requested == null || saved.equals(requested)) return;
        activeRequestId = ShowcaseClient.changeLimits(page, requested);
        deadline = activeRequestId == 0 ? 0 : System.nanoTime() + ShowcaseAdminScreen.RESPONSE_TIMEOUT;
        message = activeRequestId == 0 ? "unavailable" : "waiting";
        updateControls();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(font, title, width / 2, 9, 0xFFFFFFFF);
        graphics.text(font, text("limits.size"), left, 29, 0xFFE5E5E5);
        Component feedback = !message.isEmpty() ? status(message)
                : readLimit() == null && !input.isEmpty() ? status("invalid_limits") : text("limits.hint");
        int y = field.getBottom() + 6;
        for (var line : font.split(feedback, panelWidth)) {
            if (y + font.lineHeight >= saveButton.getY()) break;
            graphics.text(font, line, left, y, 0xFFE5E5E5);
            y += font.lineHeight + 1;
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        ShowcaseClient.abandonManagerRequest(activeRequestId);
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
