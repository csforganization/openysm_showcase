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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.gui.ShowcaseModeScreen.ModeButton;
import org.openysm.showcase.client.gui.button.FlatColorButton;
import org.openysm.showcase.client.gui.button.IconButton;
import org.openysm.showcase.client.gui.button.ModIconButton;
import org.openysm.showcase.client.gui.button.ModelButton;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.internal.gui.ModernPlayerTextureScreen;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient.RenderLook;

import java.util.EnumMap;
import java.util.Locale;

/** The native picker and texture preview applied to one session-bound maid. */
public final class MaidModelScreen extends PlayerModelScreen {
    private static final String PREFIX = "gui.openysm_showcase.showcase.";
    private static final long MODEL_WAIT_MILLIS = 60_000;
    private static final long DIRECTORY_RETRY_MILLIS = 500;
    private final @Nullable ShowcaseMaidClient.Target target;
    private final PlayerPreviewEntity currentPreview = new PlayerPreviewEntity();
    private final EnumMap<Mode, ModeButton> modeButtons = new EnumMap<>(Mode.class);
    private Button textureButton;
    private Button clearLocal;
    private Button forgetSaved;
    private @Nullable Component publicModeTooltip;
    private @Nullable Component forgetTooltip;
    private ModIconButton favorite;
    private @Nullable PendingSelection pendingSelection;
    private long modelWaitUntil;
    private long nextDirectoryAttempt;
    private @Nullable Component notice;
    private long request;

    private record PendingSelection(String model, Mode mode) {}

    public MaidModelScreen(LivingEntity maid) {
        super(Component.translatable(PREFIX + (maid instanceof TamableAnimal ? "maid.title" : "bot.title")), false);
        this.target = ShowcaseMaidClient.bind(maid);
    }

    private Component text(String key, Object... args) {
        return Component.translatable(subjectKey("maid.", key), args);
    }

    private String subjectKey(String group, String key) {
        if (target != null && target.isBot() && Language.getInstance().has(PREFIX + "bot." + key)) {
            return PREFIX + "bot." + key;
        }
        return PREFIX + group + key;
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
        moveFolderBackButton();
        favorite = addRenderableWidget(new ModIconButton(guiLeft + 5, guiTop + 65, this::currentModel));
        favorite.setTooltip(Tooltip.create(text("favorite")));
        updateFavorite();
        addRenderableWidget(button(CommonComponents.GUI_BACK, guiLeft + 5, pageY - 1, buttonWidth, this::onClose));
        Component textureLabel = Component.translatable("gui.openysm_showcase.model.texture");
        textureButton = addRenderableWidget(new FlatColorButton(guiLeft + 5, pageY + 18, buttonWidth, 14,
                textureLabel, ignored -> openCurrentTextures()));
        textureButton.setTooltip(Tooltip.create(textureLabel));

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
        if (activeTarget()) target.refreshLook();
        updatePickerControls();
    }

    private void moveFolderBackButton() {
        // The shared picker puts the folder arrow where this picker has its mode controls.
        for (var child : children()) {
            if (child instanceof IconButton folderBack && folderBack.getX() == guiLeft + previewWidth - 25
                    && folderBack.getY() == guiTop + 27) {
                folderBack.setY(guiTop + 65);
                break;
            }
        }
    }

    @Override
    public ModelButton createModelButton(int x, int y, PlayerPreviewEntity preview,
                                         ModelAssembly assembly, String modelId) {
        return new ModelButton(x, y, preview, assembly, modelId) {
            @Override
            public void onPress(InputWithModifiers input) {
                selectCard(modelId);
            }

            @Override
            protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
                super.extractContents(g, mouseX, mouseY, partialTick);
                if (activeTarget() && target.isCurrentModel(modelId)) {
                    int left = getX(), top = getY();
                    int right = left + getWidth() - 1, bottom = top + getHeight() - 1;
                    int color = 0xFFF3EEE0;
                    g.horizontalLine(left, right, top, color);
                    g.horizontalLine(left, right, bottom, color);
                    g.verticalLine(left, top + 1, bottom, color);
                    g.verticalLine(right, top + 1, bottom, color);
                }
            }
        };
    }

    private void selectCard(String model) {
        if (!canChoose()) return;
        Mode mode = target.mode();
        if (mode == Mode.PUBLIC && !target.canShare()) return;
        if (target.isCurrentModel(model) && (mode != Mode.LOCAL || !target.inheritsDefaultMode())) return;
        notice = null;
        request = 0;
        if (mode == Mode.PUBLIC && isDirectory(model)) {
            String texture = ClientModelManager.getModelContext(model).map(MaidModelScreen::defaultTexture).orElse("");
            record(target.selectModel(model, texture, null));
        } else {
            pendingSelection = new PendingSelection(model, mode);
            modelWaitUntil = Util.getMillis() + MODEL_WAIT_MILLIS;
            nextDirectoryAttempt = 0;
            selectWhenReady();
        }
        updatePickerControls();
    }

    private static boolean isDirectory(String model) {
        return ClientModelManager.isServerDirectoryModel(model) || BundledModels.contains(model);
    }

    private void selectWhenReady() {
        var selection = pendingSelection;
        if (selection == null) return;
        String model = selection.model();
        long now = Util.getMillis();
        if (!activeTarget() || !target.canLocalEdit() || target.mode() != selection.mode()) {
            pendingSelection = null;
            notice = text("selection_cancelled");
            return;
        }
        if (now >= modelWaitUntil || !ClientModelManager.getModelAssemblyMap().containsKey(model)) {
            pendingSelection = null;
            notice = text("model_missing");
            return;
        }
        if (now >= nextDirectoryAttempt && ClientModelManager.isDirectoryModelDeferred(model)) {
            ClientModelManager.requestDirectoryModel(model);
            nextDirectoryAttempt = now + DIRECTORY_RETRY_MILLIS;
        }
        var assembly = ClientModelManager.getModelContext(model).orElse(null);
        if (assembly == null) return;
        pendingSelection = null;
        String texture = defaultTexture(assembly);
        if (texture == null) {
            notice = text("model_missing");
            return;
        }
        if (selection.mode() == Mode.PUBLIC) confirmShare(model, texture);
        else record(target.selectModel(model, texture, null));
    }

    private static @Nullable String defaultTexture(ModelAssembly assembly) {
        var bundle = assembly.getAnimationBundle();
        var textures = bundle.getTextures();
        if (textures.isEmpty()) return null;
        String preferred = bundle.getDefaultTextureName();
        return preferred != null && textures.containsKey(preferred) ? preferred : textures.getKeyAt(0);
    }

    private void confirmShare(String model, String texture) {
        if (!target.canShare()) {
            notice = shareGate();
            return;
        }
        String hash = ClientModelManager.localShowcaseSourceHash(model);
        if (hash == null) {
            notice = text("local_source_required");
            return;
        }
        long reused = target.usePlayerLook(model, texture, hash);
        if (reused != 0) {
            record(reused);
            return;
        }
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                if (!activeTarget() || !target.canShare()) notice = shareGate();
                else if (target.mode() != Mode.PUBLIC) notice = text("selection_cancelled");
                else if (isDirectory(model) || !hash.equals(ClientModelManager.localShowcaseSourceHash(model))) {
                    notice = text("source_changed");
                } else if (!busy()) record(target.selectModel(model, texture, hash));
            }
            minecraft.gui.setScreen(this);
        }, text("confirm"), text("confirm_source", ClientModelCatalog.displayPath(model), texture).copy()
                .append("\n\n").append(Component.translatable("gui.openysm_showcase.showcase.public.upload_privacy")),
                Component.translatable("gui.openysm_showcase.showcase.mode.public"), CommonComponents.GUI_CANCEL));
    }

    private void openCurrentTextures() {
        if (!textureButton.active || !canChoose()) return;
        Mode mode = target.mode();
        if (mode == Mode.PUBLIC && !target.canShare()) return;
        var look = target.currentLook();
        if (look != null && !look.assembly().getAnimationBundle().getTextures().isEmpty()) {
            notice = null;
            request = 0;
            minecraft.gui.setScreen(new MaidTextureScreen(look, mode));
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (activeTarget()) target.refreshMissingLook();
        selectWhenReady();
        updatePickerControls();
        updateFavorite();
    }

    @Override
    public void removed() {
        pendingSelection = null;
        currentPreview.resetModel();
        super.removed();
    }

    @Override
    public void onClose() {
        var nearby = activeTarget() ? target.nearby() : null;
        super.onClose();
        if (nearby instanceof TamableAnimal maid) MaidPanel.reopen(maid);
    }

    @Override
    public void renderModelPreview(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int center = guiLeft + previewWidth / 2;
        centered(g, text("target", target == null ? "?" : target.name()), center, guiTop + 8, previewWidth - 8);
        String current = currentModel();
        var living = activeTarget() ? target.living() : null;
        boolean awaitingLook = activeTarget() && target.awaitingLook();
        Component label = current.isEmpty() ? text(awaitingLook ? "loading" : living == null ? "look_unavailable" : "original")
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
            if (living != null && current.isEmpty() && !awaitingLook) {
                InventoryScreen.extractEntityInInventoryFollowsMouse(g, guiLeft + 2, previewTop,
                        guiLeft + previewWidth - 2, modelTextY, previewScale,
                        0.0625f, mouseX, mouseY, living);
            } else if (!current.isEmpty() || awaitingLook) {
                centered(g, text("loading_applied"), center, (previewTop + modelTextY) / 2, previewWidth - 8);
            }
        }
        renderFeedback(g, feedback(chooseHint()), mouseX, mouseY, guiLeft + previewWidth + 8,
                guiLeft + panelWidth - 4, feedbackY());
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

    private boolean canChoose() {
        return activeTarget() && target.canLocalEdit() && !busy() && pendingSelection == null;
    }

    private static String modeKey(Mode mode) {
        return "mode." + mode.name().toLowerCase(Locale.ROOT);
    }

    private void selectMode(Mode mode) {
        if (!activeTarget() || !target.canLocalEdit() || busy()
                || target.mode() == mode && !target.inheritsDefaultMode()) return;
        if (mode == Mode.PUBLIC && !target.canShare()) return;
        pendingSelection = null;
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
        var look = editable && pendingSelection == null && (selection != Mode.PUBLIC || canShare)
                ? target.currentLook() : null;
        textureButton.active = look != null && !look.assembly().getAnimationBundle().getTextures().isEmpty();
        clearLocal.active = editable && pendingSelection == null && target.hasLocalOverride();
        // Forget selects an empty PUBLIC appearance. Only offer it while already in PUBLIC.
        forgetSaved.active = editable && pendingSelection == null && canShare && selection == Mode.PUBLIC && target.hasSavedLook();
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
            record(target.forgetPublic());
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

    private Component chooseHint() {
        if (!activeTarget() || !target.canLocalEdit() || target.mode() == Mode.PUBLIC && !target.canShare()) return shareGate();
        return text(switch (target.mode()) {
            case VANILLA -> "choose_model_vanilla";
            case LOCAL -> "choose_model_local";
            case PUBLIC -> "choose_model_public";
        });
    }

    private Component feedback(Component nextStep) {
        if (!activeTarget()) return text("unavailable");
        if (pendingSelection != null) return text("loading");
        if (notice != null) return notice;
        if (request != 0) {
            String status = ShowcaseMaidClient.status(request);
            if (status != null && !status.isEmpty()) {
                if ("unavailable".equals(status)) return text("server_untracked");
                if ("denied".equals(status)) return text("share_owner");
                if ("published".equals(status)) return text("published");
                if ("source_changed".equals(status)) return text("source_changed");
                String key = subjectKey("status.", status);
                return Language.getInstance().has(key) ? Component.translatable(key)
                        : Component.translatable(PREFIX + "status.unknown_code", status);
            }
        }
        if (busy()) return Component.translatable(PREFIX + "status.waiting");
        return nextStep;
    }

    private void renderFeedback(GuiGraphicsExtractor g, Component message, int mouseX, int mouseY,
                                int left, int right, int y) {
        int maxWidth = right - left;
        centered(g, message, (left + right) / 2, y, maxWidth);
        if (mouseX >= left && mouseX < right && mouseY >= y && mouseY < y + font.lineHeight
                && font.width(message) > maxWidth) {
            g.setTooltipForNextFrame(font, message, mouseX, mouseY);
        }
    }

    private void centered(GuiGraphicsExtractor g, Component message, int center, int y, int maxWidth) {
        String label = message.getString();
        if (font.width(label) > maxWidth) label = font.plainSubstrByWidth(label, Math.max(1, maxWidth - 6)) + "…";
        g.centeredText(font, label, center, y, 0xFFF3EEE0);
    }

    private static Button button(Component label, int x, int y, int width, Runnable action) {
        return Button.builder(label, ignored -> action.run()).bounds(x, y, width, 18).build();
    }

    /** Edits the resolved current look, including uploaded assemblies outside the card catalog. */
    private final class MaidTextureScreen extends ModernPlayerTextureScreen {
        private final Mode mode;
        private RenderLook expected;
        private @Nullable String requestedTexture;

        private MaidTextureScreen(RenderLook look, Mode mode) {
            super(MaidModelScreen.this, look.model(), look.assembly(), MaidModelScreen.this.text("textures"), true);
            this.expected = look;
            this.mode = mode;
        }

        @Override
        protected boolean isPreviewAvailable() {
            if (!activeTarget() || target.mode() != mode) return false;
            var current = target.currentLook();
            if (current == null || current.assembly() != renderContext || !current.model().equals(modelId)) return false;
            if (expected.equals(current)) {
                expected = current;
                if (!busy()) requestedTexture = null;
                return true;
            }
            if (requestedTexture == null || !requestedTexture.equals(current.texture())) return false;
            if (busy()) return true;
            if (!"maid_texture_changed".equals(ShowcaseMaidClient.status(request))) return false;
            expected = current;
            requestedTexture = null;
            return true;
        }

        @Override
        public void tick() {
            if (!isPreviewAvailable()) {
                if (request == 0 || busy() || "maid_texture_changed".equals(ShowcaseMaidClient.status(request))) {
                    notice = text("current_look_changed");
                }
                onClose();
            }
        }

        @Override
        public String currentTextureName() {
            return expected.texture();
        }

        @Override
        public void selectTexture(String name) {
            if (!isPreviewAvailable() || busy() || !target.canLocalEdit()
                    || mode == Mode.PUBLIC && !target.canShare()
                    || !textureMap.containsKey(name) || name.equals(expected.texture())) return;
            requestedTexture = name;
            record(target.changeTexture(expected, name));
            isPreviewAvailable();
        }

        @Override
        protected void onSave() {
            onClose();
        }

        @Override
        protected void renderExtras(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
            super.renderExtras(g, mouseX, mouseY, partialTick);
            Component hint = target.canLocalEdit() && (mode != Mode.PUBLIC || target.canShare())
                    ? text("choose_texture") : shareGate();
            renderFeedback(g, feedback(hint), mouseX, mouseY, panelLeft, saveBtn.getX() - 4, panelBottom - 50);
        }
    }
}
