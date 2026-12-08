package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.gui.ShowcaseModeScreen.ModeButton;
import org.openysm.showcase.client.gui.button.ModIconButton;
import org.openysm.showcase.client.gui.button.ModelButton;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.internal.gui.ModernPlayerTextureScreen;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.EnumMap;
import java.util.Locale;

/** The native picker and texture preview applied to one session-bound maid. */
public final class MaidModelScreen extends PlayerModelScreen {
    private static final String PREFIX = "gui.openysm_showcase.showcase.";
    private static final long MODEL_WAIT_MILLIS = 30_000;
    private static final long DIRECTORY_RETRY_MILLIS = 500;
    private final @Nullable ShowcaseMaidClient.Target target;
    private final PlayerPreviewEntity currentPreview = new PlayerPreviewEntity();
    private final EnumMap<Mode, ModeButton> modeButtons = new EnumMap<>(Mode.class);
    private Button clearLocal;
    private Button forgetSaved;
    private @Nullable Component publicModeTooltip;
    private @Nullable Component forgetTooltip;
    private ModIconButton favorite;
    private @Nullable String waitingModel;
    private long modelWaitUntil;
    private long nextDirectoryAttempt;
    private @Nullable Component notice;
    private long request;

    public MaidModelScreen(TamableAnimal maid) {
        super(text("title"), false);
        this.target = ShowcaseMaidClient.bind(maid);
    }

    static Component text(String key, Object... args) {
        return Component.translatable(PREFIX + "maid." + key, args);
    }

    @Override
    public void init() {
        super.init();
        int buttonWidth = previewWidth - 10;
        int modeY = guiTop + 20;
        modeButtons.clear();
        for (Mode mode : Mode.values()) {
            ModeButton control = addRenderableWidget(new ModeButton(guiLeft + 5, modeY, buttonWidth, 14,
                    text(modeKey(mode)), ignored -> selectMode(mode)));
            control.setTooltip(Tooltip.create(text(modeKey(mode) + "_hint")));
            modeButtons.put(mode, control);
            modeY += 15;
        }
        favorite = addRenderableWidget(new ModIconButton(guiLeft + 5, guiTop + 65, this::currentModel));
        favorite.setTooltip(Tooltip.create(text("favorite")));
        updateFavorite();
        addRenderableWidget(button(CommonComponents.GUI_BACK, guiLeft + 5, pageY - 1, buttonWidth, this::onClose));

        int gridLeft = guiLeft + previewWidth + 8;
        int gridRight = guiLeft + panelWidth - 4;
        int leftWidth = (gridRight - gridLeft - 4) / 2;
        int maintenanceY = pageY + 14;
        int maintenanceHeight = Math.clamp(feedbackY() - maintenanceY, 10, 14);
        clearLocal = addRenderableWidget(Button.builder(text("clear_local"), ignored -> clearLocal())
                .bounds(gridLeft, maintenanceY, leftWidth, maintenanceHeight)
                .tooltip(Tooltip.create(text("clear_local_hint"))).build());
        forgetSaved = addRenderableWidget(Button.builder(text("forget_saved"), ignored -> forgetSaved())
                .bounds(gridLeft + leftWidth + 4, maintenanceY, gridRight - gridLeft - leftWidth - 4, maintenanceHeight).build());
        publicModeTooltip = null;
        forgetTooltip = null;
        updatePickerControls();
    }

    @Override
    public ModelButton createModelButton(int x, int y, boolean locked, PlayerPreviewEntity preview,
                                         ModelAssembly assembly, String modelId) {
        return new ModelButton(x, y, locked, preview, assembly, modelId) {
            @Override
            public void onPress(InputWithModifiers input) {
                if (!locked && activeTarget()) openDraft(modelId);
            }
        };
    }

    private void openDraft(String modelId) {
        notice = null;
        waitingModel = modelId;
        modelWaitUntil = Util.getMillis() + MODEL_WAIT_MILLIS;
        nextDirectoryAttempt = 0;
        openDraftWhenReady();
    }

    private void openDraftWhenReady() {
        String modelId = waitingModel;
        if (modelId == null) return;
        long now = Util.getMillis();
        if (!activeTarget() || now >= modelWaitUntil || !ClientModelManager.getModelAssemblyMap().containsKey(modelId)) {
            waitingModel = null;
            notice = text("model_missing");
            return;
        }
        if (now >= nextDirectoryAttempt && ClientModelManager.isDirectoryModelDeferred(modelId)) {
            ClientModelManager.requestDirectoryModel(modelId);
            nextDirectoryAttempt = now + DIRECTORY_RETRY_MILLIS;
        }
        var model = ClientModelManager.getModelContext(modelId).orElse(null);
        if (model != null) {
            waitingModel = null;
            if (model.getAnimationBundle().getTextures().isEmpty()) notice = text("model_missing");
            else minecraft.gui.setScreen(new MaidTextureScreen(modelId, model));
        }
    }

    @Override
    public void tick() {
        super.tick();
        updatePickerControls();
        updateFavorite();
        openDraftWhenReady();
    }

    @Override
    public void removed() {
        waitingModel = null;
        currentPreview.resetModel();
        super.removed();
    }

    @Override
    public void onClose() {
        var nearby = activeTarget() ? target.nearby() : null;
        super.onClose();
        if (nearby != null) MaidPanel.reopen(nearby);
    }

    @Override
    public void renderModelPreview(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int center = guiLeft + previewWidth / 2;
        centered(g, text("target", target == null ? "?" : target.name()), center, guiTop + 8, previewWidth - 8);
        String current = currentModel();
        var living = activeTarget() ? target.living() : null;
        Component label = current.isEmpty() ? text(living == null ? "look_unavailable" : "original")
                : Component.literal(ClientModelCatalog.displayPath(current));
        int modelTextY = pageY - 12;
        int previewTop = guiTop + 64;
        int previewScale = Math.min(48, (modelTextY - previewTop) / 2);
        centered(g, text("current", label), center, modelTextY, previewWidth - 8);
        var look = activeTarget() ? target.currentLook() : null;
        if (look != null) {
            currentPreview.initTransientWithTexture(look.model(), look.assembly(), look.texture());
            currentPreview.getAnimationStateMachine().setCurrentAnimation("idle");
            ModelPreviewRenderer.submitLivingEntityPreview(g, guiLeft + 2, previewTop,
                    guiLeft + previewWidth - 2, modelTextY, previewScale,
                    partialTick, currentPreview, false, true);
        } else {
            currentPreview.resetModel();
            if (living != null && current.isEmpty()) {
                InventoryScreen.extractEntityInInventoryFollowsMouse(g, guiLeft + 2, previewTop,
                        guiLeft + previewWidth - 2, modelTextY, previewScale,
                        0.0625f, mouseX, mouseY, living);
            }
        }
        centered(g, feedback(null), guiLeft + previewWidth + 3 + (panelWidth - previewWidth - 3) / 2,
                feedbackY(), panelWidth - previewWidth - 11);
    }

    private int feedbackY() {
        return Math.min(pageY + 32, height - font.lineHeight);
    }

    private String currentModel() {
        return activeTarget() ? target.currentModel() : "";
    }

    private void updateFavorite() {
        favorite.visible = favorite.active = !currentModel().isEmpty();
    }

    private boolean activeTarget() {
        return target != null && target.active();
    }

    private boolean busy() {
        return request != 0 && ShowcaseMaidClient.pending(request);
    }

    private static String modeKey(Mode mode) {
        return "mode." + mode.name().toLowerCase(Locale.ROOT);
    }

    private void selectMode(Mode mode) {
        if (!activeTarget() || !target.canLocalEdit() || busy()
                || target.mode() == mode && !target.inheritsDefaultMode()) return;
        if (mode == Mode.PUBLIC && !target.canShare()) return;
        record(target.setMode(mode));
        updatePickerControls();
    }

    private void updatePickerControls() {
        boolean editable = activeTarget() && target.canLocalEdit() && !busy();
        Mode selection = activeTarget() ? target.mode() : null;
        boolean canShare = activeTarget() && target.canShare();
        for (var entry : modeButtons.entrySet()) {
            Mode mode = entry.getKey();
            ModeButton button = entry.getValue();
            button.setSelected(mode == selection);
            button.active = editable && (mode != selection || target.inheritsDefaultMode()) && (mode != Mode.PUBLIC || canShare);
        }
        Component publicHint = canShare ? text("mode.public_hint") : shareGate();
        if (!publicHint.equals(publicModeTooltip)) {
            publicModeTooltip = publicHint;
            modeButtons.get(Mode.PUBLIC).setTooltip(Tooltip.create(publicHint));
        }
        clearLocal.active = editable && target.hasLocalOverride();
        // Forget selects an empty PUBLIC appearance. Only offer it while already in PUBLIC.
        forgetSaved.active = editable && canShare && selection == Mode.PUBLIC && target.hasSavedLook();
        Component forgetHint = !canShare ? shareGate() : selection == Mode.PUBLIC
                ? text("forget_saved_hint") : text("forget_saved_public_hint");
        if (!forgetHint.equals(forgetTooltip)) {
            forgetTooltip = forgetHint;
            forgetSaved.setTooltip(Tooltip.create(forgetHint));
        }
    }

    private void clearLocal() {
        if (clearLocal.active) {
            record(target.clearLocal());
            updatePickerControls();
        }
    }

    private void forgetSaved() {
        if (forgetSaved.active) {
            record(target.apply("", "", true));
            updatePickerControls();
        }
    }

    private void record(long id) {
        request = id;
        notice = id == 0 ? text("action_unavailable") : null;
    }

    private Component shareGate() {
        if (!activeTarget()) return text("unavailable");
        if (!target.canLocalEdit()) return text("share_owner");
        return text("share_unavailable");
    }

    private Component feedback(@Nullable Component nextStep) {
        if (!activeTarget()) return text("unavailable");
        if (waitingModel != null) return text("loading");
        if (notice != null) return notice;
        if (request != 0) {
            String status = ShowcaseMaidClient.status(request);
            if (status != null && !status.isEmpty()) {
                if ("unavailable".equals(status)) return text("server_untracked");
                if ("denied".equals(status)) return text("share_owner");
                if ("published".equals(status)) return text("published");
                String key = PREFIX + "status." + status;
                return Language.getInstance().has(key) ? Component.translatable(key)
                        : Component.translatable(PREFIX + "status.unknown_code", status);
            }
        }
        if (busy()) return Component.translatable(PREFIX + "status.waiting");
        if (!target.canLocalEdit() || (!target.sharedAvailable() && (nextStep == null || target.mode() == Mode.PUBLIC))) {
            return shareGate();
        }
        return nextStep == null ? text("choose_model") : nextStep;
    }

    private void centered(GuiGraphicsExtractor g, Component message, int center, int y, int maxWidth) {
        String label = message.getString();
        if (font.width(label) > maxWidth) label = font.plainSubstrByWidth(label, Math.max(1, maxWidth - 6)) + "…";
        g.centeredText(font, label, center, y, 0xFFF3EEE0);
    }

    private static Button button(Component label, int x, int y, int width, Runnable action) {
        return Button.builder(label, ignored -> action.run()).bounds(x, y, width, 18).build();
    }

    /** Uses the shared compact-capable preview without borrowing or changing a player's appearance. */
    private final class MaidTextureScreen extends ModernPlayerTextureScreen {
        private String texture;
        private Button apply;
        private Button back;
        private @Nullable Component lastApplyHint;

        private MaidTextureScreen(String modelId, ModelAssembly model) {
            super(MaidModelScreen.this, modelId, model, text("draft"), true);
            String current = modelId.equals(target.currentModel()) ? target.currentTexture() : "";
            String preferred = model.getAnimationBundle().getDefaultTextureName();
            texture = validTexture(current) ? current : validTexture(preferred) ? preferred : textureMap.getKeyAt(0);
        }

        @Override
        protected void init() {
            super.init();
            removeWidget(saveBtn);
            saveBtn.visible = false;
            int gap = 4;
            int w = (panelRight - panelLeft - gap) / 2;
            int y = panelBottom - 56;
            apply = addRenderableWidget(button(applyLabel(), panelLeft, y, w, this::commit));
            back = addRenderableWidget(button(CommonComponents.GUI_BACK, panelLeft + w + gap, y,
                    panelRight - panelLeft - w - gap, this::onClose));
            lastApplyHint = null;
            updateControls();
        }

        @Override
        protected boolean isPreviewAvailable() {
            return activeTarget() && ClientModelManager.getModelAssemblyMap().get(modelId) == renderContext;
        }

        @Override
        public void tick() {
            if (!isPreviewAvailable()) {
                notice = text("model_missing");
                onClose();
            } else updateControls();
        }

        @Override
        public String currentTextureName() {
            return texture;
        }

        @Override
        public void selectTexture(String name) {
            if (isPreviewAvailable() && validTexture(name)) {
                texture = name;
                notice = null;
            }
        }

        private boolean validTexture(@Nullable String name) {
            return name != null && textureMap.containsKey(name);
        }

        private boolean canApply() {
            return isPreviewAvailable() && target.canLocalEdit() && !busy() && validTexture(texture);
        }

        private boolean directory() {
            return ClientModelManager.isServerDirectoryModel(modelId) || BundledModels.contains(modelId);
        }

        private Component applyLabel() {
            return text(switch (target.mode()) {
                case VANILLA -> "preview_only";
                case LOCAL -> "apply";
                case PUBLIC -> "share";
            });
        }

        private Component applyHint() {
            if (!target.canLocalEdit()) return shareGate();
            return switch (target.mode()) {
                case VANILLA -> text("preview_only_hint");
                case LOCAL -> text("apply_hint");
                case PUBLIC -> {
                    if (!target.canShare()) yield shareGate();
                    if (directory()) yield text("share_directory_hint");
                    yield text(ClientModelManager.hasLocalShowcaseSource(modelId) ? "share_hint" : "local_source_required");
                }
            };
        }

        private void updateControls() {
            apply.setMessage(applyLabel());
            apply.active = canApply() && switch (target.mode()) {
                case VANILLA -> false;
                case LOCAL -> true;
                case PUBLIC -> target.canShare() && (directory() || ClientModelManager.hasLocalShowcaseSource(modelId));
            };
            Component hint = applyHint();
            if (!hint.equals(lastApplyHint)) {
                lastApplyHint = hint;
                apply.setTooltip(Tooltip.create(hint));
            }
        }

        private void commit() {
            if (!canApply()) return;
            switch (target.mode()) {
                case VANILLA -> { }
                case LOCAL -> record(target.apply(modelId, texture, false));
                case PUBLIC -> confirmShare();
            }
            updateControls();
        }

        private void confirmShare() {
            if (!target.canShare()) return;
            if (directory()) {
                record(target.apply(modelId, texture, true));
                updateControls();
                return;
            }
            String hash = ClientModelManager.localShowcaseSourceHash(modelId);
            if (hash == null) return;
            String selectedTexture = texture;
            minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed) {
                    if (!isPreviewAvailable() || !hash.equals(ClientModelManager.localShowcaseSourceHash(modelId))) {
                        notice = text("source_changed");
                    } else if (!target.canShare()) {
                        notice = shareGate();
                    } else if (canApply() && target.mode() == Mode.PUBLIC) {
                        record(target.apply(modelId, selectedTexture, true));
                    }
                }
                minecraft.gui.setScreen(isPreviewAvailable() ? this : MaidModelScreen.this);
            }, text("confirm"), text("confirm_body", ClientModelCatalog.displayPath(modelId), selectedTexture),
                    text("share"), CommonComponents.GUI_CANCEL));
        }

        @Override
        protected void collectBlurRegions(java.util.List<int[]> out) {
            super.collectBlurRegions(out);
            for (Button control : new Button[]{apply, back}) {
                if (control != null) out.add(new int[]{control.getX(), control.getY(), control.getWidth(), control.getHeight()});
            }
        }

        @Override
        protected void renderDescription(GuiGraphicsExtractor g, int descY) {
            super.renderDescription(g, descY);
            int mid = (panelLeft + panelRight) / 2;
            int w = panelRight - panelLeft;
            g.fill(panelLeft, descY + 28, panelRight, descY + 52, 0x90000000);
            centered(g, text("draft_target", target.name(), ClientModelCatalog.displayPath(modelId)), mid, descY + 30, w - 12);
            centered(g, feedback(applyHint()), mid, descY + 41, w - 12);
        }
    }
}
