package org.openysm.showcase.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.openysm.showcase.publication.LookProtocol.Limits;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Pattern;

import static org.openysm.showcase.client.gui.ShowcaseModeScreen.canManage;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.modeKey;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.status;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.text;
import static org.openysm.showcase.publication.LookProtocol.*;

final class ShowcaseLimitsScreen extends Screen {
    private static final BigDecimal MB = BigDecimal.valueOf(BYTES_PER_MB);
    private static final BigDecimal MAX_MB = BigDecimal.valueOf(MAX_UPLOAD_MB);
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+(?:\\.[0-9]*)?");
    private static final String[] KEYS = {"size", "uploads_global", "upload_window", "pulls_client", "pulls_global"};
    private static final int[] MAX_COUNTS = {MAX_UPLOADS_GLOBAL, MAX_UPLOAD_WINDOW, MAX_PULLS_PER_CLIENT, MAX_PULLS_GLOBAL};
    private final Screen parent;
    private final int page;
    private final EditBox[] fields = new EditBox[KEYS.length];
    private final String[] values;
    private Limits saved;
    private Mode savedMode;
    private Mode defaultMode;
    private Mode savedMaidMode;
    private Mode defaultMaidMode;
    private CycleButton<Mode> defaultModeToggle;
    private CycleButton<Mode> defaultMaidModeToggle;
    private boolean uploads;
    private boolean persistActions;
    private CycleButton<Boolean> uploadToggle;
    private CycleButton<Boolean> persistActionsToggle;
    private Button saveButton;
    private long deadline;
    private long activeRequestId;
    private String message = "";
    private int left;
    private int panelWidth;

    ShowcaseLimitsScreen(Screen parent, int page, Limits limits, Mode defaultMode) {
        this(parent, page, limits, defaultMode, ShowcaseClient.policy() == null ? Mode.VANILLA
                : ShowcaseClient.policy().defaultMaidMode());
    }

    ShowcaseLimitsScreen(Screen parent, int page, Limits limits, Mode defaultMode, Mode defaultMaidMode) {
        super(text("limits.title"));
        this.parent = parent;
        this.page = page;
        values = new String[KEYS.length];
        loadSettings(limits, defaultMode, defaultMaidMode);
    }

    private void loadSettings(Limits limits, Mode mode, Mode maidMode) {
        saved = limits;
        defaultMode = savedMode = mode;
        defaultMaidMode = savedMaidMode = maidMode;
        uploads = limits.uploads();
        persistActions = limits.persistActions();
        values[0] = BigDecimal.valueOf(limits.maxUploadBytes()).divide(MB).stripTrailingZeros().toPlainString();
        values[1] = Integer.toString(limits.uploadsGlobal());
        values[2] = Integer.toString(limits.uploadWindow());
        values[3] = Integer.toString(limits.pullsPerClient());
        values[4] = Integer.toString(limits.pullsGlobal());
    }

    @Override
    protected void init() {
        panelWidth = Math.min(362, Math.max(1, width - 20));
        left = (width - panelWidth) / 2;
        int rowHeight = height < 181 ? 12 : 16;
        int rowStep = rowHeight + 2;
        int firstRow = 22;
        defaultModeToggle = addRenderableWidget(CycleButton.builder((Mode mode) -> text(modeKey(mode)), defaultMode)
                .withValues(Mode.values()).withTooltip(value -> Tooltip.create(text("limits.default_mode_hint")))
                .create(left, firstRow, panelWidth, rowHeight, text("limits.default_mode"), (button, value) -> {
                    defaultMode = value;
                    changed();
                }));
        defaultMaidModeToggle = addRenderableWidget(CycleButton.builder((Mode mode) -> text(modeKey(mode)), defaultMaidMode)
                .withValues(Mode.values()).withTooltip(value -> Tooltip.create(text("limits.default_maid_mode_hint")))
                .create(left, firstRow + rowStep, panelWidth, rowHeight, text("limits.default_maid_mode"), (button, value) -> {
                    defaultMaidMode = value;
                    changed();
                }));
        int columnWidth = (panelWidth - 8) / 2;
        int switchesY = firstRow + 2 * rowStep;
        uploadToggle = addRenderableWidget(CycleButton.onOffBuilder(uploads)
                .create(left, switchesY, columnWidth, rowHeight, text("limits.uploads"), (button, value) -> {
                    uploads = value;
                    changed();
                }));
        persistActionsToggle = addRenderableWidget(CycleButton.onOffBuilder(persistActions)
                .withTooltip(value -> Tooltip.create(text("limits.persist_actions_hint")))
                .create(left + columnWidth + 8, switchesY, columnWidth, rowHeight,
                        text("limits.persist_actions"), (button, value) -> {
                            persistActions = value;
                            changed();
                        }));
        for (int i = 0; i < fields.length; i++) {
            final int index = i;
            int x = labelX(i);
            int rowWidth = i == 0 ? panelWidth : columnWidth;
            int inputWidth = Math.min(rowWidth / 2, i == 0 ? 72 : 27);
            int y = firstRow + (i == 0 ? 3 : 4 + (i - 1) / 2) * rowStep;
            EditBox field = new EditBox(font, x + rowWidth - inputWidth, y, inputWidth, rowHeight, text("limits." + KEYS[i]));
            field.setMaxLength(i == 0 ? 24 : 2);
            field.setValue(values[i]);
            field.setTooltip(Tooltip.create(i == 0 ? text("limits.hint")
                    : text("limits." + KEYS[i] + "_hint", MAX_COUNTS[i - 1])));
            field.setResponder(value -> {
                values[index] = value;
                changed();
            });
            fields[i] = addRenderableWidget(field);
        }
        int buttonWidth = (panelWidth - 4) / 2;
        int bottom = Math.max(firstRow + 6 * rowStep + font.lineHeight + 4, height - 26);
        saveButton = addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.config.save"), b -> save())
                .bounds(left, bottom, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(left + buttonWidth + 4, bottom, buttonWidth, 20).build());
        updateControls();
    }

    private int labelX(int index) {
        return index > 0 && (index - 1) % 2 != 0 ? left + (panelWidth - 8) / 2 + 8 : left;
    }

    private void changed() {
        if (deadline == 0) message = "";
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
                if ("updated".equals(reply.status())) {
                    saved = reply.limits();
                    savedMode = reply.defaultMode();
                    savedMaidMode = reply.defaultMaidMode();
                } else if ("limits_changed".equals(reply.status())) {
                    loadSettings(reply.limits(), reply.defaultMode(), reply.defaultMaidMode());
                    defaultModeToggle.setValue(defaultMode);
                    defaultMaidModeToggle.setValue(defaultMaidMode);
                    uploadToggle.setValue(uploads);
                    persistActionsToggle.setValue(persistActions);
                    for (int i = 0; i < fields.length; i++) fields[i].setValue(values[i]);
                }
                message = reply.status();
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
        defaultModeToggle.active = editable;
        defaultMaidModeToggle.active = editable;
        uploadToggle.active = editable;
        persistActionsToggle.active = editable;
        for (EditBox field : fields) field.setEditable(editable);
        Limits requested = readLimits();
        saveButton.active = editable && requested != null && changed(requested);
    }

    private boolean changed(Limits requested) {
        return savedMode != defaultMode || savedMaidMode != defaultMaidMode || !saved.equals(requested);
    }

    private Limits readLimits() {
        if (!DECIMAL.matcher(values[0]).matches()) return null;
        try {
            BigDecimal size = new BigDecimal(values[0]);
            if (size.compareTo(MAX_MB) > 0) return null;
            int bytes = size.multiply(MB).setScale(0, RoundingMode.HALF_UP).intValueExact();
            if (size.signum() > 0) bytes = Math.max(1, bytes);
            Limits result = new Limits(uploads, bytes, Integer.parseInt(values[1]), Integer.parseInt(values[2]),
                    Integer.parseInt(values[3]), Integer.parseInt(values[4]), persistActions);
            return result.valid() ? result : null;
        } catch (ArithmeticException | NumberFormatException ignored) {
            return null;
        }
    }

    private void save() {
        if (!canManage() || deadline != 0) return;
        Limits requested = readLimits();
        if (requested == null || !changed(requested)) return;
        activeRequestId = ShowcaseClient.changeLimits(page, saved, requested, savedMode, defaultMode, savedMaidMode, defaultMaidMode);
        deadline = activeRequestId == 0 ? 0 : System.nanoTime() + ShowcaseAdminScreen.RESPONSE_TIMEOUT;
        message = activeRequestId == 0 ? "unavailable" : "waiting";
        updateControls();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(font, title, width / 2, 9, 0xFFFFFFFF);
        for (int i = 0; i < fields.length; i++) {
            EditBox field = fields[i];
            int x = labelX(i);
            int y = field.getY() + (field.getHeight() - font.lineHeight) / 2;
            String label = font.plainSubstrByWidth(field.getMessage().getString(), Math.max(1, field.getX() - x - 4));
            graphics.text(font, label, x, y, 0xFFE5E5E5);
        }
        Component feedback = !message.isEmpty() ? status(message)
                : readLimits() == null ? status("invalid_limits") : text("limits.hint");
        int y = fields[fields.length - 1].getBottom() + 5;
        for (var line : font.split(feedback, panelWidth)) {
            if (y + font.lineHeight > saveButton.getY()) break;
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
