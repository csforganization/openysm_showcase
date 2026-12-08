package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.TamableAnimal;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Edits one live maid. The native container is reopened through its packet. */
public final class MaidModelScreen extends Screen {
    private static final String PREFIX = "gui.openysm_showcase.showcase.";
    private static final int ROW_STEP = 21;
    private final ClientLevel level;
    private final int entityId;
    private final UUID maidId;
    private final List<Button> modelRows = new ArrayList<>();
    private final List<Button> textureRows = new ArrayList<>();
    private Map<String, ModelAssembly> catalog = Map.of();
    private List<String> models = List.of();
    private List<String> textures = List.of();
    private String search = "";
    private String model;
    private String texture;
    private int modelPage;
    private int texturePage;
    private Component selectionStatus;
    private ShowcaseMaidAnimatable draft;
    private long request;
    private int x, y, panelWidth, columnWidth, textureX, previewX, rows, pagingY, statusY;
    private Button modelPrev, modelNext, texturePrev, textureNext, apply, share, restore;

    public MaidModelScreen(TamableAnimal maid) {
        super(text("title"));
        this.level = (ClientLevel) maid.level();
        this.entityId = maid.getId();
        this.maidId = maid.getUUID();
        this.model = ShowcaseMaidClient.currentModel(maid);
        this.texture = ShowcaseMaidClient.currentTexture(maid);
        if (model != null && !model.isEmpty()) requestModel(model);
    }

    static Component text(String key, Object... args) {
        return Component.translatable(PREFIX + "maid." + key, args);
    }

    @Override
    protected void init() {
        panelWidth = Math.min(500, Math.max(1, width - 12));
        x = (width - panelWidth) / 2;
        rows = Math.clamp((height - 120) / ROW_STEP, 1, 7);
        y = Math.max(2, (height - (116 + ROW_STEP * rows)) / 2);
        int previewWidth = panelWidth >= 340 ? Math.min(112, panelWidth / 4) : 0;
        columnWidth = (panelWidth - 8 - previewWidth - (previewWidth > 0 ? 8 : 0)) / 2;
        textureX = x + columnWidth + 8;
        previewX = previewWidth == 0 ? x + panelWidth : textureX + columnWidth + 8;
        pagingY = y + 58 + rows * ROW_STEP;
        statusY = pagingY + 21;

        var searchBox = new EditBox(font, x, y + 27, columnWidth, 17, text("search"));
        searchBox.setMaxLength(128);
        searchBox.setHint(text("search"));
        searchBox.setValue(search);
        searchBox.setResponder(value -> {
            search = value;
            modelPage = 0;
            filterModels();
            updateControls();
        });
        addRenderableWidget(searchBox);

        modelRows.clear();
        textureRows.clear();
        for (int row = 0; row < rows; row++) {
            int index = row;
            int rowY = y + 57 + row * ROW_STEP;
            modelRows.add(button(Component.empty(), x, rowY, columnWidth, () -> selectModel(index)));
            textureRows.add(button(Component.empty(), textureX, rowY, columnWidth, () -> selectTexture(index)));
        }
        modelPrev = button(Component.literal("‹"), x, pagingY, 19, () -> movePage(false, -1));
        modelNext = button(Component.literal("›"), x + columnWidth - 19, pagingY, 19, () -> movePage(false, 1));
        texturePrev = button(Component.literal("‹"), textureX, pagingY, 19, () -> movePage(true, -1));
        textureNext = button(Component.literal("›"), textureX + columnWidth - 19, pagingY, 19, () -> movePage(true, 1));
        modelPrev.setTooltip(Tooltip.create(text("previous")));
        texturePrev.setTooltip(Tooltip.create(text("previous")));
        modelNext.setTooltip(Tooltip.create(text("next")));
        textureNext.setTooltip(Tooltip.create(text("next")));

        int footer = Math.min(height - 20, statusY + 17);
        int actionWidth = (panelWidth - 9) / 4;
        apply = button(text("apply"), x, footer, actionWidth, this::applyLocal);
        share = button(text("share"), x + actionWidth + 3, footer, actionWidth, this::confirmShare);
        restore = button(text("restore"), x + (actionWidth + 3) * 2, footer, actionWidth, this::restoreOriginal);
        button(CommonComponents.GUI_BACK, x + (actionWidth + 3) * 3, footer, actionWidth, this::onClose);
        updateControls();
    }

    private Button button(Component label, int left, int top, int width, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(left, top, width, 18).build());
    }

    private TamableAnimal liveMaid() {
        if (minecraft.player == null || minecraft.player.level() != level || minecraft.level != level
                || !(level.getEntity(entityId) instanceof TamableAnimal maid) || !maid.getUUID().equals(maidId)
                || !MaidIntegration.isMaid(maid) || !maid.isAlive() || maid.isRemoved()
                || minecraft.player.distanceToSqr(maid) >= 25.0) return null;
        return maid;
    }

    @Override
    public void tick() {
        updateControls();
    }

    private void filterModels() {
        String query = search.strip().toLowerCase(Locale.ROOT);
        models = catalog.keySet().stream()
                .filter(id -> ClientModelCatalog.displayPath(id).toLowerCase(Locale.ROOT).contains(query))
                .sorted(Comparator.comparing(ClientModelCatalog::displayPath, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Comparator.naturalOrder()))
                .toList();
    }

    private void updateControls() {
        var nextCatalog = ClientModelManager.getModelAssemblyMap();
        if (catalog != nextCatalog) {
            catalog = nextCatalog;
            filterModels();
        }
        var assembly = model == null || model.isEmpty() ? null : ClientModelManager.getModelContext(model).orElse(null);
        textures = assembly == null ? List.of() : assembly.getAnimationBundle().getTextures().getKeys().stream().toList();
        if (!textures.isEmpty() && !hasSelectedTexture()) {
            String preferred = assembly.getModelData().getModelProperties().getDefaultTexture();
            texture = textures.contains(preferred) ? preferred : textures.getFirst();
        }
        modelPage = Math.min(modelPage, pages(models) - 1);
        texturePage = Math.min(texturePage, pages(textures) - 1);
        showRows(modelRows, models, modelPage, model, true);
        showRows(textureRows, textures, texturePage, texture, false);
        modelPrev.active = modelPage > 0;
        modelNext.active = modelPage + 1 < pages(models);
        texturePrev.active = texturePage > 0;
        textureNext.active = texturePage + 1 < pages(textures);

        var maid = liveMaid();
        boolean editable = maid != null && ShowcaseMaidClient.canEdit(maid) && !busy();
        apply.active = editable && hasSelectedTexture();
        boolean directory = isDirectorySelection(model);
        boolean localSource = ClientModelManager.hasLocalShowcaseSource(model);
        share.active = apply.active && (directory || localSource) && ShowcaseMaidClient.canShare(maid);
        boolean privateLook = maid != null && ShowcaseMaidClient.hasLocalOverride(maid);
        restore.setMessage(text(privateLook ? "clear_local" : "restore"));
        restore.active = editable && (privateLook || !empty(ShowcaseMaidClient.currentModel(maid)));
        share.setTooltip(Tooltip.create(text(directory ? "share_directory_hint"
                : localSource ? "share_hint" : "local_source_required")));
    }

    private void showRows(List<Button> widgets, List<String> items, int page, String selected, boolean modelColumn) {
        for (int row = 0; row < widgets.size(); row++) {
            Button button = widgets.get(row);
            int index = page * rows + row;
            button.visible = button.active = index < items.size();
            if (!button.visible) continue;
            String id = items.get(index);
            String label = modelColumn ? ClientModelCatalog.displayPath(id) : id;
            String shown = (Objects.equals(id, selected) ? "✓ " : "") + label;
            if (font.width(shown) > columnWidth - 8) shown = font.plainSubstrByWidth(shown, columnWidth - 16) + "…";
            button.setMessage(Component.literal(shown));
            button.setTooltip(Tooltip.create(Component.literal(label)));
        }
    }

    private int pages(List<String> list) {
        return Math.max(1, (list.size() + rows - 1) / rows);
    }

    private void movePage(boolean texturesColumn, int offset) {
        if (texturesColumn) texturePage += offset;
        else modelPage += offset;
        updateControls();
    }

    private void selectModel(int row) {
        int index = modelPage * rows + row;
        if (index >= models.size()) return;
        String id = models.get(index);
        if (!id.equals(model)) {
            model = id;
            texture = null;
            texturePage = 0;
        }
        requestModel(id);
        updateControls();
    }

    private static void requestModel(String id) {
        if (ClientModelManager.isDirectoryModelDeferred(id)) ClientModelManager.requestDirectoryModel(id);
        else ClientModelManager.getModelContext(id);
    }

    private void selectTexture(int row) {
        int index = texturePage * rows + row;
        if (index < textures.size()) texture = textures.get(index);
        updateControls();
    }

    private boolean hasSelectedTexture() {
        return texture != null && textures.contains(texture);
    }

    private boolean busy() {
        return request != 0 && ShowcaseMaidClient.pending(request);
    }

    private static boolean empty(String value) {
        return value == null || value.isEmpty();
    }

    private void applyLocal() {
        var maid = liveMaid();
        if (maid != null && ShowcaseMaidClient.canEdit(maid) && !busy() && hasSelectedTexture()) {
            selectionStatus = null;
            request = ShowcaseMaidClient.apply(maid, model, texture, false);
        }
        updateControls();
    }

    private static boolean isDirectorySelection(String id) {
        return !empty(id) && (ClientModelManager.isServerDirectoryModel(id) || BundledModels.contains(id));
    }

    private void confirmShare() {
        var maid = liveMaid();
        if (maid == null || busy() || !ShowcaseMaidClient.canEdit(maid) || !ShowcaseMaidClient.canShare(maid)
                || !hasSelectedTexture()) return;
        selectionStatus = null;
        if (isDirectorySelection(model)) {
            request = ShowcaseMaidClient.apply(maid, model, texture, true);
            updateControls();
            return;
        }
        if (!ClientModelManager.hasLocalShowcaseSource(model)) return;
        String confirmedModel = model;
        String confirmedTexture = texture;
        String sourceHash = ClientModelManager.localShowcaseSourceHash(confirmedModel);
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            var target = liveMaid();
            if (confirmed && target != null && !busy() && ShowcaseMaidClient.canEdit(target)
                    && ShowcaseMaidClient.canShare(target)) {
                if (sourceHash != null && sourceHash.equals(ClientModelManager.localShowcaseSourceHash(confirmedModel))) {
                    request = ShowcaseMaidClient.apply(target, confirmedModel, confirmedTexture, true);
                } else {
                    selectionStatus = text("source_changed");
                }
            }
            minecraft.gui.setScreen(this);
        }, text("confirm"), text("confirm_body", ClientModelCatalog.displayPath(confirmedModel), confirmedTexture),
                text("share"), CommonComponents.GUI_CANCEL));
    }

    private void restoreOriginal() {
        var maid = liveMaid();
        if (maid != null && !busy() && ShowcaseMaidClient.canEdit(maid)) {
            selectionStatus = null;
            request = ShowcaseMaidClient.restoreDefault(maid);
        }
        updateControls();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var maid = liveMaid();
        graphics.centeredText(font, title, width / 2, y + 2, 0xFFFFFFFF);
        if (maid != null) {
            String current = ShowcaseMaidClient.currentModel(maid);
            Component label = empty(current) ? text("original") : Component.literal(ClientModelCatalog.displayPath(current));
            graphics.centeredText(font, font.plainSubstrByWidth(text("current", label).getString(), panelWidth),
                    width / 2, y + 14, 0xFFD5D5D5);
        }
        graphics.text(font, text("models"), x, y + 46, 0xFFFFFFFF);
        graphics.text(font, text("textures"), textureX, y + 46, 0xFFFFFFFF);
        if (models.isEmpty()) graphics.text(font, text("no_models"), x + 2, y + 61, 0xFFD5D5D5);
        if (textures.isEmpty() && !empty(model)) {
            Component message = catalog.containsKey(model) ? text("loading") : text("model_missing");
            for (var line : font.split(message, columnWidth - 4)) {
                graphics.text(font, line, textureX + 2, y + 61, 0xFFD5D5D5);
                break;
            }
        }
        graphics.centeredText(font, (modelPage + 1) + "/" + pages(models), x + columnWidth / 2, pagingY + 5, 0xFFD5D5D5);
        graphics.centeredText(font, (texturePage + 1) + "/" + pages(textures), textureX + columnWidth / 2,
                pagingY + 5, 0xFFD5D5D5);
        if (maid != null && previewX < x + panelWidth) {
            int right = x + panelWidth;
            graphics.fill(previewX, y + 57, right, pagingY, 0x80161920);
            var assembly = hasSelectedTexture() ? ClientModelManager.getModelContext(model).orElse(null) : null;
            if (assembly != null) {
                if (draft == null) draft = new ShowcaseMaidAnimatable(maid);
                ShowcaseMaidRenderer.extractDraft(graphics, maid, draft,
                        new ShowcaseMaidClient.RenderLook(model, texture, assembly), previewX, y + 57, right, pagingY, mouseX, mouseY);
            } else {
                InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, previewX, y + 57, right, pagingY,
                        Math.min(right - previewX, pagingY - y - 57) / 2, 0.0625F, mouseX, mouseY, maid);
            }
            graphics.centeredText(font, text("preview"), (previewX + right) / 2, y + 46, 0xFFFFFFFF);
        }
        Component feedback = feedback(maid);
        graphics.centeredText(font, font.plainSubstrByWidth(feedback.getString(), panelWidth), width / 2, statusY, 0xFFFFE5B0);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private Component feedback(TamableAnimal maid) {
        if (maid == null) return text("unavailable");
        if (selectionStatus != null) return selectionStatus;
        String code = request == 0 ? null : ShowcaseMaidClient.status(request);
        if (empty(code)) return busy() ? Component.translatable(PREFIX + "status.waiting") : Component.empty();
        String key = PREFIX + "status." + code;
        return Language.getInstance().has(key) ? Component.translatable(key)
                : Component.translatable(PREFIX + "status.unknown_code", code);
    }

    @Override
    public void removed() {
        draft = null;
        super.removed();
    }

    @Override
    public void onClose() {
        var maid = liveMaid();
        if (maid != null) MaidPanel.reopen(maid);
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
