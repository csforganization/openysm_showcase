package org.openysm.showcase.client.gui;

import org.openysm.showcase.publication.LookProtocol.Limits;
import org.openysm.showcase.publication.LookProtocol.ManagerPage;
import org.openysm.showcase.publication.client.ShowcaseClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import static org.openysm.showcase.client.gui.ShowcaseModeScreen.canManage;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.status;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.text;

final class ShowcaseLimitsScreen extends Screen {
    private static final String[] KEYS = {"packed", "unpacked", "uploads_global", "upload_window", "pulls_client", "pulls_global"};
    private final Screen parent;
    private final int page;
    private final String[] values = new String[KEYS.length];
    private final EditBox[] fields = new EditBox[KEYS.length];
    private boolean uploads;
    private Limits saved;
    private long deadline;
    private long activeRequestId;
    private String message = "";
    private CycleButton<Boolean> uploadToggle;
    private Button saveButton;
    private int left;
    private int panelWidth;
    private int feedbackY;

    ShowcaseLimitsScreen(Screen parent, int page, Limits limits) {
        super(text("limits.title"));
        this.parent = parent;
        this.page = page;
        this.saved = limits;
        this.uploads = limits.uploads();
        int[] initial = {limits.maxPacked(), limits.maxUnpacked(), limits.uploadsGlobal(),
                limits.uploadWindow(), limits.pullsPerClient(), limits.pullsGlobal()};
        for (int i = 0; i < values.length; i++) values[i] = Integer.toString(initial[i]);
    }

    @Override
    protected void init() {
        panelWidth = Math.min(362, Math.max(1, width - 20));
        left = (width - panelWidth) / 2;
        boolean compact = compact();
        int controlHeight = compact ? 16 : 20;
        int top = 25;
        uploadToggle = addRenderableWidget(CycleButton.onOffBuilder(uploads).create(left, top, panelWidth, controlHeight,
                text("limits.uploads"), (button, value) -> uploads = value));
        int columns = compact ? 2 : 1;
        int columnWidth = (panelWidth - (columns - 1) * 8) / columns;
        int inputWidth = Math.min(62, Math.max(1, columnWidth / 2));
        for (int i = 0; i < fields.length; i++) {
            final int field = i;
            int x = left + (i % columns) * (columnWidth + 8);
            int y = top + controlHeight + 5 + (i / columns) * (controlHeight + 4);
            Component label = text("limits." + KEYS[i]);
            EditBox box = new EditBox(font, x + columnWidth - inputWidth, y, inputWidth, controlHeight, label);
            box.setMaxLength(i < 2 ? 8 : 2);
            box.setValue(values[i]);
            box.setResponder(value -> values[field] = value);
            fields[i] = addRenderableWidget(box);
        }
        int widthPerButton = (panelWidth - 4) / 2;
        int bottom = height - 26;
        saveButton = addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.config.save"), b -> save())
                .bounds(left, bottom, widthPerButton, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(left + widthPerButton + 4, bottom, widthPerButton, 20).build());
        feedbackY = fields[fields.length - 1].getBottom() + 6;
        updateControls();
    }

    @Override
    public void tick() {
        if (!canManage()) {
            message = "denied";
            if (deadline != 0) ShowcaseClient.abandonManagerRequest(activeRequestId);
            activeRequestId = 0;
            deadline = 0;
        } else if (deadline != 0) {
            ManagerPage reply = ShowcaseClient.manager();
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
        uploadToggle.active = editable;
        for (EditBox field : fields) field.setEditable(editable);
        saveButton.active = editable && !saved.equals(readLimits());
    }

    private Limits readLimits() {
        try {
            int[] parsed = new int[values.length];
            for (int i = 0; i < values.length; i++) {
                parsed[i] = Integer.parseInt(values[i]);
            }
            return new Limits(uploads, parsed[0], parsed[1], parsed[2], parsed[3], parsed[4], parsed[5]);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private void save() {
        if (!canManage() || deadline != 0) return;
        Limits value = readLimits();
        if (value == null || !value.valid()) {
            message = "invalid_limits";
            return;
        }
        activeRequestId = ShowcaseClient.changeLimits(page, value);
        deadline = activeRequestId == 0 ? 0 : System.nanoTime() + ShowcaseAdminScreen.RESPONSE_TIMEOUT;
        message = activeRequestId == 0 ? "unavailable" : "waiting";
        updateControls();
    }

    private boolean compact() {
        return height < 265;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(font, title, width / 2, 9, 0xFFFFFFFF);
        for (int i = 0; i < fields.length; i++) {
            EditBox box = fields[i];
            int x = left;
            if (compact() && i % 2 != 0) x += (panelWidth - 8) / 2 + 8;
            int y = box.getY() + (box.getHeight() - font.lineHeight) / 2;
            String key = "limits." + KEYS[i] + (compact() ? "_short" : "");
            graphics.text(font, font.plainSubstrByWidth(text(key).getString(), Math.max(1, box.getX() - x - 4)),
                    x, y, 0xFFE5E5E5);
        }
        Component feedback = message.isEmpty() ? text("limits.hint") : status(message);
        int y = feedbackY;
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
