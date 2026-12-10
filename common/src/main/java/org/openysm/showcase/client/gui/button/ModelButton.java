package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.client.animation.AnimationTracker;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.gui.ModelMetadataPresenter;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.model.PlayerModelBundle;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.client.upload.IResourceLocatable;
import org.openysm.showcase.client.upload.UploadManager;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SRequestSwitchModelPacket;
import org.openysm.showcase.resource.models.Metadata;
import org.openysm.showcase.util.FileTypeUtil;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMaps;
import net.minecraft.ChatFormatting;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.gpu.Pie;

import java.util.List;
import java.util.Objects;

public class ModelButton extends Button {

    private static final Identifier ICON_TEXTURE = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/icon.png");

    public final boolean isStarred;

    private final int backgroundColor;

    public final ModelAssembly renderContext;

    public final PlayerPreviewEntity modelIdHolder;

    private final String modelId;

    private final String modelName;

    private final String authorName;

    private final double animationDuration;

    private final boolean disablePreviewRotation;

    private final Component displayName;

    private final String targetModelId;

    private boolean showSourceInTooltip;

    @Nullable
    private IResourceLocatable backgroundTexture;

    @Nullable
    private IResourceLocatable foregroundTexture;

    @Nullable
    private String cachedLanguage;

    @Nullable
    private List<Component> tooltipLines;

    @Nullable
    private List<Component> detailedTooltipLines;

    private long lastHoverTime;

    public ModelButton(int x, int y, boolean isAuthLocked, PlayerPreviewEntity playerPreviewEntity, ModelAssembly textureRegistry) {
        this(x, y, isAuthLocked, playerPreviewEntity, textureRegistry, playerPreviewEntity.getModelId());
    }

    public ModelButton(int x, int y, boolean isAuthLocked, PlayerPreviewEntity playerPreviewEntity, ModelAssembly textureRegistry, String targetModelId) {
        super(x, y, 52, 90, createDisplayName(targetModelId, textureRegistry), button -> {
        }, DEFAULT_NARRATION);
        this.targetModelId = targetModelId;
        this.backgroundTexture = null;
        this.foregroundTexture = null;
        this.tooltipLines = null;
        this.detailedTooltipLines = null;
        this.lastHoverTime = -1L;
        this.isStarred = isAuthLocked;
        this.backgroundColor = isAuthLocked ? 2130706432 : -12369342;
        this.renderContext = textureRegistry;
        this.modelIdHolder = playerPreviewEntity;
        this.disablePreviewRotation = textureRegistry.getModelData().getModelProperties().isDisablePreviewRotation();
        this.displayName = Component.literal(fileLabel(targetModelId));
        this.backgroundTexture = textureRegistry.getTextureRegistry().getGuiBackground() == null ? null : UploadManager.getOrCreateLocatableWithSize(textureRegistry.getTextureRegistry().getGuiBackground(), true, 200);
        this.foregroundTexture = textureRegistry.getTextureRegistry().getGuiForeground() == null ? null : UploadManager.getOrCreateLocatableWithSize(textureRegistry.getTextureRegistry().getGuiForeground(), true, 200);
        PlayerModelBundle animationBundle = ClientModelManager.isModelPending(this.targetModelId) ? null : textureRegistry.getAnimationBundle();
        Object2ReferenceMap<String, Animation> bundles = animationBundle == null ? Object2ReferenceMaps.emptyMap() : animationBundle.getMainAnimations();
        if (bundles.containsKey("hover")) {
            this.modelId = "hover";
        } else {
            this.modelId = "empty";
        }
        if (bundles.containsKey("hover_fadeout")) {
            this.modelName = "hover_fadeout";
            this.animationDuration = bundles.get("hover_fadeout").animationLength * 50.0f;
        } else {
            this.modelName = "empty";
            this.animationDuration = 0.0d;
        }
        if (bundles.containsKey("focus")) {
            this.authorName = "focus";
        } else {
            this.authorName = "empty";
        }
    }

    public String targetModelId() {
        return this.targetModelId;
    }

    public void showSourceInTooltip() {
        this.showSourceInTooltip = true;
    }

    private static String fileLabel(String modelId) {
        return FileTypeUtil.getNameWithoutArchiveExtension(ClientModelCatalog.displayPath(modelId));
    }

    private static MutableComponent createDisplayName(String modelId, ModelAssembly modelAssembly) {
        Metadata metadata2 = modelAssembly.getModelData().getExtraInfo();
        if (metadata2 == null || StringUtils.isBlank(metadata2.getName())) {
            return Component.literal(fileLabel(modelId));
        }
        return Component.literal(ModelMetadataPresenter.getLocalizedModelString(modelAssembly, "metadata.name", metadata2.getName()));
    }

    public Component getMessage() {
        if (GeneralConfig.SHOW_MODEL_ID_FIRST.get().booleanValue()) {
            return this.displayName;
        }
        return super.getMessage();
    }

    @Override
    public void onPress(InputWithModifiers input) {
        LocalPlayer localPlayer;
        if (this.isStarred) return;
        if (ClientModelManager.requestDirectoryModel(this.targetModelId)) {
            // The server resolves the default texture and validates the exact directory reference.
            if (ShowcaseClient.mode() == Mode.PUBLIC) ShowcaseClient.select(this.targetModelId, "");
            return;
        }
        if (ClientModelManager.isModelPending(this.targetModelId)) return;
        if (!this.isStarred && (localPlayer = Minecraft.getInstance().player) != null) {
            String selectedId = this.targetModelId;
            String texture = this.modelIdHolder.getCurrentTextureName();
            if (ShowcaseClient.select(selectedId, texture)) return;
            PlayerCapability.get(localPlayer).ifPresent(cap -> {
                if (YSMChannelClientImpl.isClientConnected() && !ClientOnlyMode.isForced() && !ClientModelCatalog.isLocalKey(selectedId)) {
                    if (cap.hasMolangVars(this.renderContext.getModelData().getHashId())) {
                        cap.initModelWithTexture(selectedId, texture);
                        YSMChannelClientImpl.sendToServer(new C2SRequestSwitchModelPacket(cap.getModelId(), cap.getCurrentTextureName()));
                    } else {
                        YSMChannelClientImpl.sendToServer(new C2SRequestSwitchModelPacket(selectedId, texture));
                    }
                    return;
                }
                cap.initModelWithTexture(selectedId, texture);
                ClientOnlySelection.save(selectedId, texture);
            });
        }
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick) {
        AnimationTracker c0117x8455a741Mo1262xaffeef43 = this.modelIdHolder.getAnimationStateMachine();
        if (!this.isStarred && (isHovered() || isFocused())) {
            ClientModelManager.requestDirectoryModel(this.targetModelId);
        }
        if (isHovered()) {
            this.lastHoverTime = Util.getMillis();
            c0117x8455a741Mo1262xaffeef43.setPreviousAnimation(this.modelId);
        } else if (Util.getMillis() - this.lastHoverTime < this.animationDuration) {
            c0117x8455a741Mo1262xaffeef43.setPreviousAnimation(this.modelName);
        } else {
            c0117x8455a741Mo1262xaffeef43.setPreviousAnimation("empty");
        }
        if (isFocused()) {
            c0117x8455a741Mo1262xaffeef43.setQueuedAnimation(this.authorName);
        } else {
            c0117x8455a741Mo1262xaffeef43.setQueuedAnimation("empty");
        }
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        int x = getX();
        int y = getY();
        guiGraphics.fill(x, y, x + this.width, y + this.height, this.backgroundColor);
        if (this.backgroundTexture != null) {
            this.backgroundTexture.getResourceLocation().ifPresent(texture -> guiGraphics.blit(RenderPipelines.GUI_TEXTURED,
                    texture, x, y, 0.0f, 0.0f, this.width, this.height, this.width, this.height));
        }
        if (ClientModelManager.isModelPending(this.targetModelId)) {
            drawLoading(guiGraphics, x + this.width / 2.0f, y + (this.height - 20) / 2.0f, 8.0f);
        } else {
            ModelPreviewRenderer.submitLivingEntityPreview(guiGraphics, x, y, x + this.width, y + this.height - 20,
                    30, partialTick, this.modelIdHolder, this.disablePreviewRotation, true);
        }
        if (this.foregroundTexture != null || this.isStarred) guiGraphics.nextStratum();
        if (this.foregroundTexture != null) {
            this.foregroundTexture.getResourceLocation().ifPresent(texture -> guiGraphics.blit(RenderPipelines.GUI_TEXTURED,
                    texture, x, y, 0.0f, 0.0f, this.width, this.height, this.width, this.height));
        }
        List<FormattedCharSequence> lines = font.split(getMessage(), 45);
        if (lines.size() > 1) {
            guiGraphics.text(font, lines.get(0), x + (this.width - font.width(lines.get(0))) / 2, y + this.height - 19, 0xFFF3EFE0, true);
            guiGraphics.text(font, lines.get(1), x + (this.width - font.width(lines.get(1))) / 2, y + this.height - 10, 0xFFF3EFE0, true);
        } else {
            guiGraphics.centeredText(font, getMessage(), x + this.width / 2, y + this.height - 15, 0xFFF3EEE0);
        }
        if (!this.isStarred && isHoveredOrFocused()) {
            guiGraphics.horizontalLine(x, x + this.width - 1, y, -790560);
            guiGraphics.horizontalLine(x, x + this.width - 1, y + this.height - 1, -790560);
            guiGraphics.verticalLine(x, y + 1, y + this.height - 2, -790560);
            guiGraphics.verticalLine(x + this.width - 1, y + 1, y + this.height - 2, -790560);
        }
        if (this.isStarred) guiGraphics.fill(x, y, x + this.width, y + this.height, -1625152990);
        if (minecraft.player != null) {
            StarModelsCapability.get(minecraft.player).ifPresent(cap -> {
                if (ClientModelManager.isFavorite(this.targetModelId, cap::containsModel)) {
                    guiGraphics.blit(RenderPipelines.GUI_TEXTURED, ICON_TEXTURE, x + this.width - 14, y, 16.0f, 0.0f, 16, 16, 256, 256);
                }
            });
        }
    }

    public static void drawLoading(GuiGraphicsExtractor guiGraphics, float centerX, float centerY, float radius) {
        float thickness = Math.max(1.5f, radius * 0.28f);
        float inner = radius - thickness;
        float time = (System.nanoTime() % 10_000_000_000L) / 1.0E9f;

        Pie.draw(guiGraphics, centerX, centerY, inner, radius, 0.0f, Pie.tau, 0x33FFFFFF);

        float sweepPhase = (time % 2.0f) / 2.0f;
        float eased = 0.5f - 0.5f * Mth.cos(sweepPhase * Pie.tau);
        float sweep = Mth.lerp(eased, 0.12f, 0.78f) * Pie.tau;
        float start = ((time % 1.4f) / 1.4f) * Pie.tau + sweepPhase * Pie.tau;

        Pie.draw(guiGraphics, centerX, centerY, inner, radius, start, start + sweep, 0xFFF3D08A);
    }

    public void renderTooltip(GuiGraphicsExtractor guiGraphics, Screen screen, int mouseX, int mouseY) {
        if (!isHovered()) return;
        Minecraft mc = Minecraft.getInstance();
        String selected = mc.getLanguageManager().getSelected();
        if (!Objects.equals(this.cachedLanguage, selected)) {
            this.cachedLanguage = selected;
            this.detailedTooltipLines = null;
            this.tooltipLines = null;
        }
        if (mc.hasShiftDown()) {
            if (this.detailedTooltipLines == null) {
                this.detailedTooltipLines = buildTooltip(selected, true);
            }
            guiGraphics.setTooltipForNextFrame(mc.font, this.detailedTooltipLines, java.util.Optional.empty(), mouseX, mouseY);
        } else {
            if (this.tooltipLines == null) {
                this.tooltipLines = buildTooltip(selected, false);
            }
            guiGraphics.setTooltipForNextFrame(mc.font, this.tooltipLines, java.util.Optional.empty(), mouseX, mouseY);
        }
    }

    private List<Component> buildTooltip(String locale, boolean detailed) {
        var lines = ModelMetadataPresenter.buildModelTooltip(this.renderContext, locale,
                ClientModelCatalog.displayPath(this.targetModelId), detailed);
        if (this.showSourceInTooltip) {
            String source = BundledModels.contains(this.targetModelId) ? "gui.openysm_showcase.model.source.builtin"
                    : ClientModelCatalog.isLocalKey(this.targetModelId) ? "gui.openysm_showcase.model.source.local"
                    : "gui.openysm_showcase.model.source.server";
            lines.add(Component.translatable(source).withStyle(ChatFormatting.GRAY));
        }
        return lines;
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        return !this.isStarred && super.mouseClicked(event, doubleClick);
    }
}