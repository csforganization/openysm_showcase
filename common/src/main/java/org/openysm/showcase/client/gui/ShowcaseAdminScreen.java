package org.openysm.showcase.client.gui;

import org.openysm.showcase.publication.LookProtocol.Kind;
import org.openysm.showcase.publication.LookProtocol.ManagerPage;
import org.openysm.showcase.publication.LookProtocol.Row;
import org.openysm.showcase.publication.client.ShowcaseClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static org.openysm.showcase.client.gui.ShowcaseModeScreen.canManage;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.status;
import static org.openysm.showcase.client.gui.ShowcaseModeScreen.text;

public final class ShowcaseAdminScreen extends Screen {
    static final long RESPONSE_TIMEOUT = TimeUnit.SECONDS.toNanos(10);
    private static final int ROW_HEIGHT = 24;
    private final Screen parent;
    private final List<Button> entries = new ArrayList<>();
    private ManagerPage page;
    private int serverPage;
    private int rowOffset;
    private boolean startAtEnd;
    private long deadline;
    private long activeRequestId;
    private String message = "";
    private Button refresh;
    private Button limits;
    private Button previous;
    private Button next;
    private int panelWidth;
    private int footerY;

    public ShowcaseAdminScreen(Screen parent) {
        super(text("admin.title"));
        this.parent = parent;
    }

    @Override
    public void added() {
        if (page == null && deadline == 0 && canManage()) requestPage(serverPage, false);
    }

    @Override
    protected void init() {
        panelWidth = Math.min(440, Math.max(1, width - 20));
        int left = (width - panelWidth) / 2;
        footerY = height - 28;
        int top = 40;
        int rows = Math.clamp((footerY - 24 - top) / ROW_HEIGHT, 1, 16);
        entries.clear();
        for (int i = 0; i < rows; i++) {
            final int slot = i;
            Button button = addRenderableWidget(Button.builder(Component.empty(), ignored -> confirmRevoke(slot))
                    .bounds(left, top + i * ROW_HEIGHT, panelWidth, 20).build());
            entries.add(button);
        }
        int buttonWidth = Math.max(1, (panelWidth - 16) / 5);
        previous = addRenderableWidget(Button.builder(Component.literal("<"), b -> navigate(false))
                .bounds(left, footerY, buttonWidth, 20).tooltip(Tooltip.create(text("admin.previous"))).build());
        next = addRenderableWidget(Button.builder(Component.literal(">"), b -> navigate(true))
                .bounds(left + buttonWidth + 4, footerY, buttonWidth, 20).tooltip(Tooltip.create(text("admin.next"))).build());
        refresh = addRenderableWidget(Button.builder(text("admin.refresh"), b -> requestPage(serverPage, false))
                .bounds(left + 2 * (buttonWidth + 4), footerY, buttonWidth, 20).build());
        limits = addRenderableWidget(Button.builder(text("limits.title"), b -> openLimits())
                .bounds(left + 3 * (buttonWidth + 4), footerY, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(left + 4 * (buttonWidth + 4), footerY, buttonWidth, 20).build());
        if (page != null) rowOffset = Math.min(rowOffset / rows * rows, lastLocalPage(page));
        updateWidgets();
    }

    @Override
    public void tick() {
        if (!canManage()) {
            page = null;
            if (deadline != 0) ShowcaseClient.abandonManagerRequest(activeRequestId);
            activeRequestId = 0;
            deadline = 0;
            message = "denied";
        } else {
            ManagerPage response = ShowcaseClient.manager();
            if (deadline != 0 && response != null && response.requestId() == activeRequestId) accept(response);
            if (deadline != 0 && System.nanoTime() - deadline >= 0) {
                ShowcaseClient.abandonManagerRequest(activeRequestId);
                activeRequestId = 0;
                deadline = 0;
                page = null;
                message = "request_timeout";
            }
        }
        updateWidgets();
    }

    private void accept(ManagerPage response) {
        deadline = 0;
        activeRequestId = 0;
        message = response.status();
        if ("denied".equals(message)) {
            page = null;
        } else {
            serverPage = response.page();
            page = response;
            rowOffset = startAtEnd ? lastLocalPage(response) : Math.min(rowOffset, lastLocalPage(response));
        }
        startAtEnd = false;
    }

    private int lastLocalPage(ManagerPage response) {
        int slots = Math.max(1, entries.size());
        return Math.max(0, response.rows().size() - 1) / slots * slots;
    }

    private void requestPage(int target, boolean atEnd) {
        if (!canManage() || deadline != 0) return;
        if (target != serverPage) rowOffset = 0;
        serverPage = target;
        startAtEnd = atEnd;
        startRequest(ShowcaseClient.manage(target));
    }

    private void startRequest(long requestId) {
        activeRequestId = requestId;
        deadline = requestId == 0 ? 0 : System.nanoTime() + RESPONSE_TIMEOUT;
        message = requestId == 0 ? "unavailable" : "waiting";
    }

    private void navigate(boolean forward) {
        if (deadline != 0 || !canManage()) return;
        if (forward) {
            if (page == null) return;
            if (rowOffset < lastLocalPage(page)) rowOffset += entries.size();
            else if (page.more()) requestPage(serverPage + 1, false);
        } else if (rowOffset > 0 && page != null) {
            rowOffset -= entries.size();
        } else if (serverPage > 0) {
            requestPage(serverPage - 1, true);
        }
        updateWidgets();
    }

    private void openLimits() {
        if (canManage() && page != null && deadline == 0) {
            minecraft.gui.setScreen(new ShowcaseLimitsScreen(this, serverPage, ShowcaseClient.policy().limits()));
        }
    }

    private void confirmRevoke(int slot) {
        if (!canManage() || page == null || deadline != 0 || rowOffset + slot >= page.rows().size()) return;
        Row row = page.rows().get(rowOffset + slot);
        if (!revocable(row)) return;
        int targetPage = serverPage;
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && canManage()) {
                startRequest(ShowcaseClient.revoke(targetPage, row.player(), row.revision()));
            }
            minecraft.gui.setScreen(this);
        }, text("admin.revoke"), text("admin.revoke_confirm", row.name(), row.model(), row.revision()),
                text("admin.revoke_short"), CommonComponents.GUI_CANCEL));
    }

    private static boolean revocable(Row row) {
        return row.pending() || row.kind() == Kind.CUSTOM || row.kind() == Kind.DIRECTORY;
    }

    private void updateWidgets() {
        boolean permitted = canManage();
        boolean ready = permitted && deadline == 0;
        refresh.active = ready;
        limits.active = ready && page != null;
        previous.active = ready && (serverPage > 0 || rowOffset > 0);
        next.active = ready && page != null && (rowOffset < lastLocalPage(page) || page.more());
        for (int i = 0; i < entries.size(); i++) {
            Button button = entries.get(i);
            int index = rowOffset + i;
            boolean visible = permitted && page != null && page.page() == serverPage && index < page.rows().size();
            button.visible = visible;
            if (!visible) continue;
            Row row = page.rows().get(index);
            Component state = text(row.pending() ? "kind.pending" : "kind." + row.kind().name().toLowerCase(Locale.ROOT));
            button.setMessage(text("admin.row", row.name(), row.model(), state));
            boolean canRevoke = revocable(row);
            button.active = ready && canRevoke;
            Component details = text("admin.row_details", row.name(), row.model(), state, row.revision(), row.bytes());
            button.setTooltip(Tooltip.create(canRevoke ? details.copy().append("\n").append(text("admin.revoke")) : details));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(font, title, width / 2, 9, 0xFFFFFFFF);
        Component position = page == null || page.rows().isEmpty() ? text("admin.page", (long) serverPage + 1)
                : text("admin.page_rows", (long) serverPage + 1, rowOffset + 1,
                        Math.min(page.rows().size(), rowOffset + entries.size()), page.rows().size());
        graphics.centeredText(font, position, width / 2, 24, 0xFFE5E5E5);
        Component feedback = "ok".equals(message) ? Component.empty() : status(message);
        if (feedback.getString().isEmpty() && page != null && page.rows().isEmpty()) feedback = text("admin.empty");
        if (!feedback.getString().isEmpty()) {
            int y = footerY - 23;
            for (var line : font.split(feedback, panelWidth)) {
                if (y + font.lineHeight > footerY) break;
                graphics.centeredText(font, line, width / 2, y, 0xFFE5E5E5);
                y += font.lineHeight + 1;
            }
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
