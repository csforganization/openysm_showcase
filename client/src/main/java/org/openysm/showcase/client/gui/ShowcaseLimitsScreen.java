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
import org.openysm.showcase.publication.LookProtocol.ManagerPage;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static org.openysm.showcase.client.gui.ShowcaseModeScreen.modeKey;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.status;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.text;
import static org.openysm.showcase.publication.LookProtocol.*;

final class ShowcaseLimitsScreen extends Screen {
    private static final BigDecimal MB = BigDecimal.valueOf(BYTES_PER_MB);
    private static final BigDecimal MAX_MB = BigDecimal.valueOf(MAX_UPLOAD_MB);
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+(?:\\.[0-9]*)?");
    private static final Pattern WHOLE_NUMBER = Pattern.compile("[0-9]+");
    private static final String[] KEYS = {"size", "uploads_global", "upload_window", "pulls_client", "pulls_global"};
    private static final int[] MAX_COUNTS = {MAX_UPLOADS_GLOBAL, MAX_UPLOAD_WINDOW, MAX_PULLS_PER_CLIENT, MAX_PULLS_GLOBAL};
    private final ShowcaseAdminScreen parent;
    private final EditBox[] fields = new EditBox[KEYS.length];
    private final String[] values = new String[KEYS.length];
    private ManagerPage saved;
    private Mode defaultMode;
    private Mode defaultMaidMode;
    private Mode savedBotMode, defaultBotMode;
    private CycleButton<Mode> defaultModeToggle;
    private CycleButton<Mode> defaultMaidModeToggle;
    private CycleButton<Mode> defaultBotModeToggle;
    private boolean uploads;
    private boolean persistActions;
    private String expiryDaysText;
    private String maidExpiryDaysText;
    private EditBox expiryField;
    private EditBox maidExpiryField;
    private CycleButton<Boolean> uploadToggle;
    private CycleButton<Boolean> persistActionsToggle;
    private Button saveButton;
    private long deadline;
    private long activeRequestId;
    private String message = "";
    private int left;
    private int panelWidth;

    ShowcaseLimitsScreen(ShowcaseAdminScreen parent, ManagerPage snapshot) {
        super(text("limits.title"));
        this.parent = parent;
        loadSettings(snapshot);
    }

    private void loadSettings(ManagerPage snapshot) {
        saved = snapshot;
        Limits limits = snapshot.limits();
        defaultMode = snapshot.defaultMode();
        defaultMaidMode = snapshot.defaultMaidMode();
        savedBotMode = defaultBotMode = ShowcaseClient.managerBotMode();
        uploads = limits.uploads();
        persistActions = limits.persistActions();
        expiryDaysText = Integer.toString(snapshot.publicLookExpiryDays());
        maidExpiryDaysText = Integer.toString(snapshot.maidDeathLookExpiryDays());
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
        int firstRow = 22;
        int bottom = height - 26;
        int rowGap = height < 180 ? 1 : 2;
        int feedbackHeight = 5 + 2 * font.lineHeight + 1;
        int rows = defaultBotMode == null ? 8 : 9;
        int rowHeight = Math.clamp((bottom - firstRow - (rows - 1) * rowGap - feedbackHeight) / rows, 8, 16);
        int rowStep = rowHeight + rowGap;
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
        if (defaultBotMode != null) {
            defaultBotModeToggle = addRenderableWidget(CycleButton.builder((Mode mode) -> text(modeKey(mode)), defaultBotMode)
                    .withValues(Mode.values()).withTooltip(value -> Tooltip.create(text("limits.default_bot_mode_hint")))
                    .create(left, switchesY, panelWidth, rowHeight, text("limits.default_bot_mode"), (button, value) -> {
                        defaultBotMode = value;
                        changed();
                    }));
            switchesY += rowStep;
        }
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
            int y = switchesY + (i == 0 ? 1 : 2 + (i - 1) / 2) * rowStep;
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
        expiryField = addExpiryField(switchesY + 4 * rowStep, rowHeight, "limits.public_look_expiry",
                expiryDaysText, MAX_PUBLIC_LOOK_EXPIRY_DAYS, value -> expiryDaysText = value);
        maidExpiryField = addExpiryField(switchesY + 5 * rowStep, rowHeight, "limits.maid_death_look_expiry",
                maidExpiryDaysText, MAX_MAID_DEATH_LOOK_EXPIRY_DAYS, value -> maidExpiryDaysText = value);
        int buttonWidth = (panelWidth - 4) / 2;
        saveButton = addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.config.save"), b -> save())
                .bounds(left, bottom, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(left + buttonWidth + 4, bottom, buttonWidth, 20).build());
        updateControls();
    }

    private EditBox addExpiryField(int y, int rowHeight, String key, String value, int maximum, Consumer<String> setter) {
        int expiryWidth = Math.min(panelWidth / 2, 58);
        EditBox field = new EditBox(font, left + panelWidth - expiryWidth, y, expiryWidth, rowHeight, text(key));
        field.setMaxLength(24);
        field.setValue(value);
        field.setTooltip(Tooltip.create(text(key + "_hint", maximum)));
        field.setResponder(next -> {
            setter.accept(next);
            changed();
        });
        return addRenderableWidget(field);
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
        if (!parent.permitted()) {
            ShowcaseClient.abandonManagerRequest(activeRequestId);
            activeRequestId = 0;
            deadline = 0;
            message = "denied";
        } else if (deadline != 0) {
            var reply = ShowcaseClient.manager();
            if (reply != null && reply.requestId() == activeRequestId) {
                activeRequestId = 0;
                deadline = 0;
                if ("updated".equals(reply.status()) || "limits_changed".equals(reply.status())) {
                    loadSettings(reply);
                    defaultModeToggle.setValue(defaultMode);
                    defaultMaidModeToggle.setValue(defaultMaidMode);
                    if (defaultBotModeToggle != null) defaultBotModeToggle.setValue(defaultBotMode);
                    uploadToggle.setValue(uploads);
                    persistActionsToggle.setValue(persistActions);
                    for (int i = 0; i < fields.length; i++) fields[i].setValue(values[i]);
                    expiryField.setValue(expiryDaysText);
                    maidExpiryField.setValue(maidExpiryDaysText);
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
        boolean editable = parent.permitted() && deadline == 0;
        defaultModeToggle.active = editable;
        defaultMaidModeToggle.active = editable;
        if (defaultBotModeToggle != null) defaultBotModeToggle.active = editable;
        uploadToggle.active = editable;
        persistActionsToggle.active = editable;
        for (EditBox field : fields) field.setEditable(editable);
        expiryField.setEditable(editable);
        maidExpiryField.setEditable(editable);
        saveButton.active = editable && canSave(readLimits(), readExpiryDays(expiryDaysText), readExpiryDays(maidExpiryDaysText));
    }

    private boolean canSave(Limits requested, int expiryDays, int maidExpiryDays) {
        return requested != null && validPublicLookExpiry(expiryDays) && validMaidDeathLookExpiry(maidExpiryDays)
                && (saved.defaultMode() != defaultMode || saved.defaultMaidMode() != defaultMaidMode || savedBotMode != defaultBotMode
                || saved.publicLookExpiryDays() != expiryDays || saved.maidDeathLookExpiryDays() != maidExpiryDays
                || !saved.limits().equals(requested));
    }

    private static int readExpiryDays(String value) {
        if (!WHOLE_NUMBER.matcher(value).matches()) return -1;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return -1;
        }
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
        if (!parent.permitted() || deadline != 0) return;
        Limits requested = readLimits();
        int expiryDays = readExpiryDays(expiryDaysText);
        int maidExpiryDays = readExpiryDays(maidExpiryDaysText);
        if (!canSave(requested, expiryDays, maidExpiryDays)) return;
        activeRequestId = ShowcaseClient.changeLimits(saved, requested, defaultMode, defaultMaidMode,
                savedBotMode, defaultBotMode, expiryDays, maidExpiryDays);
        deadline = activeRequestId == 0 ? 0 : System.nanoTime() + ShowcaseAdminScreen.RESPONSE_TIMEOUT;
        message = activeRequestId == 0 ? "unavailable" : "waiting";
        updateControls();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(font, title, width / 2, 9, 0xFFFFFFFF);
        for (int i = 0; i < fields.length; i++) drawLabel(graphics, fields[i], labelX(i));
        drawLabel(graphics, expiryField, left);
        drawLabel(graphics, maidExpiryField, left);
        Component feedback;
        if (!message.isEmpty()) feedback = status(message);
        else if (!validPublicLookExpiry(readExpiryDays(expiryDaysText))) {
            feedback = text("limits.public_look_expiry_invalid", MAX_PUBLIC_LOOK_EXPIRY_DAYS);
        } else if (!validMaidDeathLookExpiry(readExpiryDays(maidExpiryDaysText))) {
            feedback = text("limits.maid_death_look_expiry_invalid", MAX_MAID_DEATH_LOOK_EXPIRY_DAYS);
        } else if (readLimits() == null) feedback = status("invalid_limits");
        else feedback = text("limits.hint");
        int y = maidExpiryField.getBottom() + 5;
        for (var line : font.split(feedback, panelWidth)) {
            if (y + font.lineHeight > saveButton.getY()) break;
            graphics.text(font, line, left, y, 0xFFE5E5E5);
            y += font.lineHeight + 1;
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void drawLabel(GuiGraphicsExtractor graphics, EditBox field, int x) {
        int y = field.getY() + (field.getHeight() - font.lineHeight) / 2;
        String label = font.plainSubstrByWidth(field.getMessage().getString(), Math.max(1, field.getX() - x - 4));
        graphics.text(font, label, x, y, 0xFFE5E5E5);
    }

    @Override
    public void removed() {
        ShowcaseClient.abandonManagerRequest(activeRequestId);
    }

    @Override
    public void onClose() {
        parent.returnFromLimits(saved);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
