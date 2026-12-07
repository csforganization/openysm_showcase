package org.openysm.showcase.client.gui;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.publication.LookProtocol.Appearance;
import org.openysm.showcase.publication.LookProtocol.Kind;
import org.openysm.showcase.publication.LookProtocol.ManagerPage;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.LookProtocol.Row;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.openysm.showcase.client.gui.ShowcaseModeScreen.canManage;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.status;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.text;

public final class ShowcaseAdminScreen extends Screen {
    static final long RESPONSE_TIMEOUT = TimeUnit.SECONDS.toNanos(10);
    private static final long ASSET_WAIT = TimeUnit.SECONDS.toNanos(30);
    private static final int TOP = 36;
    private static final int ROW_HEIGHT = 18;
    private final Screen parent;
    private final List<Button> entries = new ArrayList<>();
    private final List<Row> displayedRows = new ArrayList<>();
    private final AdminLookPreview preview = new AdminLookPreview();
    private ClientPacketListener connection;
    private ManagerPage page;
    private int requestedPage;
    private int rowOffset;
    private boolean startAtEnd;
    private long deadline;
    private long activeRequestId;
    private String message = "";
    private UUID selectedPlayer;
    private long inspectionId;
    private long inspectionDeadline;
    private String requestedDirectory;
    private Appearance inspectedLook;
    private boolean inspectionFailed;
    private Button retry;
    private Button revoke;
    private Button refresh;
    private Button limits;
    private Button previous;
    private Button next;
    private int panelLeft;
    private int panelWidth;
    private int rosterWidth;
    private int footerY;

    public ShowcaseAdminScreen(Screen parent) {
        super(text("admin.title"));
        this.parent = parent;
    }

    @Override
    public void added() {
        if (connection != minecraft.getConnection()) {
            abandonPageRequest();
            clearSelection();
            connection = minecraft.getConnection();
            page = null;
            requestedPage = 0;
            rowOffset = 0;
        }
        if (page == null && deadline == 0 && canManage()) requestPage(requestedPage, false);
        else if (canManage() && deadline == 0 && selectedPlayer != null && inspectionId == 0) inspectSelected();
    }

    @Override
    protected void init() {
        panelWidth = Math.min(440, Math.max(1, width - 16));
        panelLeft = (width - panelWidth) / 2;
        rosterWidth = (panelWidth - 6) * 47 / 100;
        int previewLeft = panelLeft + rosterWidth + 6;
        int previewWidth = panelLeft + panelWidth - previewLeft;
        footerY = height - 26;
        int bodyHeight = Math.max(1, footerY - 28 - TOP);
        int rows = Math.clamp(bodyHeight / ROW_HEIGHT + (bodyHeight % ROW_HEIGHT >= 16 ? 1 : 0), 1, 16);
        entries.clear();
        displayedRows.clear();
        for (int i = 0; i < rows; i++) {
            int slot = i;
            entries.add(addRenderableWidget(Button.builder(Component.empty(), ignored -> select(slot))
                    .bounds(panelLeft, TOP + slot * ROW_HEIGHT, rosterWidth, 16)
                    .createNarration(fallback -> narrateRow(slot, fallback.get())).build()));
            displayedRows.add(null);
        }
        preview.setRectangle(previewWidth, bodyHeight, previewLeft, TOP);
        addRenderableWidget(preview);
        int retryWidth = Math.min(66, previewWidth - 8);
        retry = addRenderableWidget(Button.builder(text("admin.preview_retry"), b -> inspectSelected())
                .bounds(previewLeft + (previewWidth - retryWidth) / 2, TOP + bodyHeight - 20, retryWidth, 16).build());

        int x = panelLeft;
        int gap = 4;
        int navWidth = 18;
        int actionSpace = panelWidth - 5 * gap - 2 * navWidth;
        int refreshWidth = actionSpace * 44 / 168;
        int limitsWidth = actionSpace * 37 / 168;
        int revokeWidth = actionSpace * 47 / 168;
        previous = addRenderableWidget(Button.builder(Component.literal("<"), b -> navigate(false))
                .bounds(x, footerY, navWidth, 20).tooltip(Tooltip.create(text("admin.previous")))
                .createNarration(ignored -> Button.wrapDefaultNarrationMessage(text("admin.previous"))).build());
        x += navWidth + gap;
        next = addRenderableWidget(Button.builder(Component.literal(">"), b -> navigate(true))
                .bounds(x, footerY, navWidth, 20).tooltip(Tooltip.create(text("admin.next")))
                .createNarration(ignored -> Button.wrapDefaultNarrationMessage(text("admin.next"))).build());
        x += navWidth + gap;
        refresh = addRenderableWidget(Button.builder(text("admin.refresh"), b -> requestPage(currentPage(), false))
                .bounds(x, footerY, refreshWidth, 20).build());
        x += refreshWidth + gap;
        limits = addRenderableWidget(Button.builder(text("limits.title"), b -> openLimits())
                .bounds(x, footerY, limitsWidth, 20).build());
        x += limitsWidth + gap;
        revoke = addRenderableWidget(Button.builder(text("admin.revoke_short"), b -> confirmRevoke())
                .bounds(x, footerY, revokeWidth, 20).tooltip(Tooltip.create(text("admin.revoke"))).build());
        x += revokeWidth + gap;
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(x, footerY, panelLeft + panelWidth - x, 20).build());
        if (page != null) {
            int selected = indexOfSelected();
            rowOffset = selected < 0 ? Math.min(rowOffset / rows * rows, lastLocalPage(page)) : selected / rows * rows;
        }
        updateWidgets();
    }

    @Override
    public void tick() {
        if (!permitted()) {
            page = null;
            abandonPageRequest();
            clearSelection();
            message = "denied";
        } else {
            ManagerPage response = ShowcaseClient.manager();
            if (deadline != 0 && response != null && response.requestId() == activeRequestId) accept(response);
            if (deadline != 0 && System.nanoTime() - deadline >= 0) {
                abandonPageRequest();
                message = "request_timeout";
            }
            updatePreview();
        }
        updateWidgets();
    }

    private boolean permitted() {
        return connection != null && connection == minecraft.getConnection() && canManage();
    }

    private void accept(ManagerPage response) {
        boolean changedPage = page == null || page.page() != response.page();
        deadline = 0;
        activeRequestId = 0;
        message = response.status();
        if ("denied".equals(message)) {
            page = null;
            clearSelection();
        } else {
            requestedPage = response.page();
            page = response;
            if (changedPage) rowOffset = startAtEnd ? lastLocalPage(response) : 0;
            else rowOffset = Math.min(rowOffset, lastLocalPage(response));
            Row selected = selectedRow();
            if (selected == null) clearSelection();
            else if (inspectionId == 0 || inspectedLook != null && inspectedLook.revision() < selected.revision()) inspectSelected();
        }
        startAtEnd = false;
    }

    private int indexOfSelected() {
        if (selectedPlayer != null && page != null) {
            for (int i = 0; i < page.rows().size(); i++) {
                if (page.rows().get(i).player().equals(selectedPlayer)) return i;
            }
        }
        return -1;
    }

    private int currentPage() {
        return page == null ? requestedPage : page.page();
    }

    private int lastLocalPage(ManagerPage response) {
        int slots = Math.max(1, entries.size());
        return Math.max(0, response.rows().size() - 1) / slots * slots;
    }

    private void requestPage(int target, boolean atEnd) {
        if (!permitted() || deadline != 0) return;
        if (target != currentPage()) clearSelection();
        requestedPage = target;
        startAtEnd = atEnd;
        startRequest(ShowcaseClient.manage(target));
    }

    private void startRequest(long requestId) {
        activeRequestId = requestId;
        deadline = requestId == 0 ? 0 : System.nanoTime() + RESPONSE_TIMEOUT;
        message = requestId == 0 ? "unavailable" : "waiting";
        if (refresh != null) updateWidgets();
    }

    private void abandonPageRequest() {
        ShowcaseClient.abandonManagerRequest(activeRequestId);
        deadline = 0;
        activeRequestId = 0;
    }

    private void navigate(boolean forward) {
        if (deadline != 0 || !permitted() || page == null) return;
        if (forward && rowOffset < lastLocalPage(page)) {
            clearSelection();
            rowOffset += entries.size();
        } else if (forward && page.more()) {
            requestPage(page.page() + 1, false);
        } else if (!forward && rowOffset > 0) {
            clearSelection();
            rowOffset -= entries.size();
        } else if (!forward && page.page() > 0) {
            requestPage(page.page() - 1, true);
        }
        updateWidgets();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (delta != 0 && mouseX >= panelLeft && mouseX < panelLeft + rosterWidth
                && mouseY >= TOP && mouseY < preview.getBottom()) {
            navigate(delta < 0);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, delta);
    }

    private Row rowAt(int slot) {
        int index = rowOffset + slot;
        return page != null && index < page.rows().size() ? page.rows().get(index) : null;
    }

    private Row selectedRow() {
        int index = indexOfSelected();
        return index >= rowOffset && index < rowOffset + entries.size() ? page.rows().get(index) : null;
    }

    private void select(int slot) {
        Row row = rowAt(slot);
        if (!permitted() || deadline != 0 || row == null) return;
        if (row.player().equals(selectedPlayer)) {
            if (inspectionFailed) inspectSelected();
            return;
        }
        clearSelection();
        selectedPlayer = row.player();
        inspectSelected();
    }

    private void inspectSelected() {
        if (!permitted() || selectedPlayer == null) return;
        long previous = inspectionId;
        resetPreview();
        preview.showMessage(text("admin.preview_loading"));
        inspectionId = ShowcaseClient.inspect(selectedPlayer);
        if (inspectionId == 0) {
            ShowcaseClient.stopInspection(previous);
            failInspection(text("admin.preview_unavailable"));
        } else {
            inspectionDeadline = System.nanoTime() + RESPONSE_TIMEOUT;
        }
        updateWidgets();
    }

    private void stopInspection() {
        long previous = inspectionId;
        resetPreview();
        if (previous != 0) ShowcaseClient.stopInspection(previous);
    }

    private void resetPreview() {
        preview.clear();
        inspectionId = 0;
        inspectionDeadline = 0;
        requestedDirectory = null;
        inspectedLook = null;
        inspectionFailed = false;
    }

    private void clearSelection() {
        stopInspection();
        selectedPlayer = null;
    }

    private void failInspection(Component reason) {
        stopInspection();
        preview.showMessage(reason);
        inspectionFailed = true;
    }

    private void updatePreview() {
        if (inspectionId == 0) return;
        var inspection = ShowcaseClient.inspection();
        if (inspection == null || inspection.requestId() != inspectionId) {
            if (inspectedLook != null || timedOut()) failInspection(status("request_timeout"));
            return;
        }
        Appearance look = inspection.look();
        if (look == null || !look.player().equals(selectedPlayer)) {
            failInspection(inspection.status().isEmpty() ? text("admin.preview_unavailable") : status(inspection.status()));
            return;
        }
        if (inspectedLook == null || inspectedLook.revision() != look.revision()) {
            preview.clear();
            requestedDirectory = null;
            inspectionDeadline = System.nanoTime() + ASSET_WAIT;
            inspectionFailed = false;
        }
        inspectedLook = look;
        var info = connection.getPlayerInfo(look.player());
        var skin = info == null ? DefaultPlayerSkin.get(look.player()) : info.getSkin();
        boolean local = localOnly(look.mode(), look.kind());
        if (local || look.kind() == Kind.VANILLA || look.kind() == Kind.FORCED_VANILLA) {
            Component note = local ? text("admin.preview_local") : Component.empty();
            preview.showAvatar(skin, "", "", null, Map.of(), note);
            inspectionDeadline = 0;
            inspectionFailed = false;
            return;
        }
        ModelAssembly assembly = null;
        if (look.kind() == Kind.CUSTOM) {
            assembly = ShowcaseClient.inspectionAssembly();
        } else if (ClientModelCatalog.isDirectoryKey(look.model()) && !ClientModelManager.hasLocalShowcaseSource(look.model())) {
            if (!look.model().equals(requestedDirectory)) {
                ClientModelManager.requestDirectoryModel(look.model());
                requestedDirectory = look.model();
            }
            assembly = ClientModelManager.getModelContext(look.model()).orElse(null);
        }
        if (assembly == null) {
            String failure = look.kind() == Kind.CUSTOM ? ShowcaseClient.inspectionStatus() : "";
            if (!failure.isEmpty() && !"waiting".equals(failure)) {
                showAssetFailure(status(failure));
            } else if (timedOut()) {
                showAssetFailure(text("admin.preview_slow"));
            } else {
                if (inspectionDeadline == 0) inspectionDeadline = System.nanoTime() + ASSET_WAIT;
                preview.showMessage(text("admin.preview_loading"));
                inspectionFailed = false;
            }
            return;
        }
        var textures = assembly.getAnimationBundle().getTextures();
        if (textures.size() == 0 || !look.texture().isEmpty() && !textures.containsKey(look.texture())) {
            showAssetFailure(text("admin.preview_texture_missing"));
            return;
        }
        String texture = look.texture().isEmpty() ? textures.getKeyAt(0) : look.texture();
        String model = look.kind() == Kind.CUSTOM ? "showcase:" + look.sha256() : look.model();
        preview.showAvatar(skin, model, texture, assembly, look.values(), Component.empty());
        inspectionDeadline = 0;
        inspectionFailed = false;
    }

    private void showAssetFailure(Component reason) {
        preview.showMessage(reason);
        inspectionFailed = true;
    }

    private boolean timedOut() {
        return inspectionDeadline != 0 && System.nanoTime() - inspectionDeadline >= 0;
    }

    private void openLimits() {
        if (permitted() && deadline == 0 && page != null) {
            minecraft.gui.setScreen(new ShowcaseLimitsScreen(this, page.page(), ShowcaseClient.policy().limits()));
        }
    }

    private void confirmRevoke() {
        Row row = selectedRow();
        Appearance look = inspectedLook;
        if (!permitted() || !canRevoke(row, look) || deadline != 0) return;
        int targetPage = page.page();
        String model = look.model().isEmpty() ? kind(look.kind()).getString() : look.model();
        BooleanConsumer decision = confirmed -> {
            if (confirmed && permitted()) startRequest(ShowcaseClient.revoke(targetPage, look.player(), look.revision()));
            minecraft.gui.setScreen(this);
        };
        minecraft.gui.setScreen(new ConfirmScreen(decision,
                text("admin.revoke"), text("admin.revoke_confirm", row.name(), fit(model, 132), look.revision()),
                text("admin.revoke_short"), CommonComponents.GUI_CANCEL) {
            @Override
            protected void addButtons(LinearLayout layout) {
                int buttonWidth = Math.min(150, (width - 24) / 2);
                yesButton = layout.addChild(Button.builder(yesButtonComponent, b -> decision.accept(true))
                        .width(buttonWidth).build());
                noButton = layout.addChild(Button.builder(noButtonComponent, b -> decision.accept(false))
                        .width(buttonWidth).build());
            }
        });
    }

    private static boolean canRevoke(Row row, Appearance look) {
        return row != null && look != null && row.player().equals(look.player()) && look.mode() == Mode.PUBLIC
                && (look.kind() == Kind.CUSTOM || look.kind() == Kind.DIRECTORY
                || row.revision() == look.revision() && row.pending());
    }

    private void updateWidgets() {
        boolean permitted = permitted();
        boolean ready = permitted && deadline == 0;
        refresh.active = ready;
        limits.active = ready && page != null;
        previous.active = ready && page != null && (page.page() > 0 || rowOffset > 0);
        next.active = ready && page != null && (rowOffset < lastLocalPage(page) || page.more());
        revoke.active = ready && canRevoke(selectedRow(), inspectedLook);
        retry.visible = permitted && inspectionFailed && selectedPlayer != null;
        retry.active = ready && retry.visible;
        if (getFocused() == retry && !retry.visible || getFocused() == preview && !preview.active) clearFocus();
        for (int i = 0; i < entries.size(); i++) {
            Button button = entries.get(i);
            Row row = permitted ? rowAt(i) : null;
            button.visible = row != null;
            button.active = ready && button.visible;
            if (Objects.equals(row, displayedRows.get(i))) continue;
            displayedRows.set(i, row);
            if (row != null) {
                button.setMessage(Component.literal(fit(row.name(), button.getWidth() - 12)));
                button.setTooltip(Tooltip.create(rowInfo(row)));
            } else if (getFocused() == button) {
                clearFocus();
            }
        }
    }

    private MutableComponent narrateRow(int slot, MutableComponent fallback) {
        Row row = rowAt(slot);
        if (row == null) return fallback;
        Component description = rowInfo(row);
        if (row.player().equals(selectedPlayer)) {
            MutableComponent selection = text("admin.row_selected", description);
            if (!preview.feedback().getString().isEmpty()) selection.append(". ").append(preview.feedback());
            description = selection;
        }
        return Button.wrapDefaultNarrationMessage(description);
    }

    private Component rowInfo(Row row) {
        Component kind = effectiveKind(row.mode(), row.kind());
        if (row.pending()) kind = text("admin.pending_kind", kind);
        String model = localOnly(row.mode(), row.kind()) || row.model().isEmpty() ? "—" : row.model();
        return text("admin.row_details", row.name(), model, kind, row.revision(), row.bytes());
    }

    private static Component effectiveKind(Mode mode, Kind kind) {
        return localOnly(mode, kind) ? text("mode.local") : kind(kind);
    }

    private static boolean localOnly(Mode mode, Kind kind) {
        return mode == Mode.LOCAL && kind != Kind.FORCED_DIRECTORY && kind != Kind.FORCED_VANILLA;
    }

    private static Component kind(Kind kind) {
        return text("kind." + kind.name().toLowerCase(Locale.ROOT));
    }

    private String fit(String value, int maxWidth) {
        if (font.width(value) <= maxWidth) return value;
        return font.plainSubstrByWidth(value, Math.max(0, maxWidth - font.width("…"))) + "…";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (!permitted() && selectedPlayer != null) clearSelection();
        else if (permitted()) updatePreview();
        updateWidgets();
        graphics.centeredText(font, title, width / 2, 8, 0xFFFFFFFF);
        Component position = page == null || page.rows().isEmpty() ? text("admin.page", (long) currentPage() + 1)
                : text("admin.page_rows", (long) currentPage() + 1, rowOffset + 1,
                        Math.min(page.rows().size(), rowOffset + entries.size()), page.rows().size());
        graphics.centeredText(font, fit(position.getString(), panelWidth), width / 2, 21, 0xFFE5E5E5);

        Component feedback = "ok".equals(message) ? Component.empty() : status(message);
        if (feedback.getString().isEmpty() && page != null && page.rows().isEmpty()) feedback = text("admin.empty");
        if (!feedback.getString().isEmpty()) {
            int y = preview.getBottom() + 4;
            for (var line : font.split(feedback, rosterWidth)) {
                if (y + font.lineHeight > footerY) break;
                graphics.text(font, line, panelLeft, y, 0xFFE5E5E5);
                y += font.lineHeight + 1;
            }
        }
        Row selected = selectedRow();
        if (selected != null) drawSelection(graphics, selected, mouseX, mouseY);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        if (selected != null) {
            int y = TOP + (indexOfSelected() - rowOffset) * ROW_HEIGHT;
            graphics.verticalLine(panelLeft + 2, y + 3, y + 12, 0xFF91C7FF);
        }
    }

    private void drawSelection(GuiGraphicsExtractor graphics, Row row, int mouseX, int mouseY) {
        Appearance look = inspectedLook;
        Component kind = look == null ? effectiveKind(row.mode(), row.kind()) : effectiveKind(look.mode(), look.kind());
        if (row.pending() && (look == null || look.revision() == row.revision())) kind = text("admin.pending_kind", kind);
        boolean localOnly = look == null ? localOnly(row.mode(), row.kind()) : localOnly(look.mode(), look.kind());
        String model = localOnly ? "" : look == null ? row.model() : look.model();
        String texture = localOnly || look == null ? "" : look.texture();
        int limit = preview.getWidth();
        int x = preview.getX();
        int y = preview.getBottom() + 4;
        graphics.text(font, fit(kind.getString(), limit), x, y, 0xFFE5E5E5);
        String asset = texture.isEmpty() ? model : text("admin.model_texture", model, texture).getString();
        graphics.text(font, fit(asset, limit), x, y + font.lineHeight + 1, 0xFFAEC3D8);
        if (mouseX >= x && mouseX < x + limit && mouseY >= y && mouseY < footerY) {
            graphics.setTooltipForNextFrame(Component.literal(row.name()).append("\n").append(kind)
                    .append("\n").append(asset), mouseX, mouseY);
        }
    }

    @Override
    public void removed() {
        abandonPageRequest();
        stopInspection();
    }

    @Override
    public void onClose() {
        clearSelection();
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
