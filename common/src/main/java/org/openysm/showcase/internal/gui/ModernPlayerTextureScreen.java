package org.openysm.showcase.internal.gui;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SRequestSwitchModelPacket;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.gui.TexturePreviewModel;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.util.data.OrderedStringMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.openysm.showcase.internal.gui.components.AnimationRow;
import org.openysm.showcase.internal.gui.components.TextureGrid;
import org.openysm.showcase.internal.gui.components.buttons.FooterButton;
import org.openysm.showcase.internal.gui.components.buttons.IconButton;
import org.openysm.showcase.internal.gui.components.buttons.TabButton;
import org.openysm.showcase.internal.gui.components.groups.CategoryGroup;
import org.openysm.showcase.internal.gui.components.groups.TextureGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ModernPlayerTextureScreen extends OptionScreen {

    private static final Identifier ICON_TEXTURE = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/icon.png");
    private static final List<String> CATEGORY_ORDER = List.of("_textures", "main", "extra", "arm", "fp_arm", "tac", "carryon", "parcool", "swem", "slashblade", "tlm", "immersive_melodies", "irons_spell_books", "arrow");

    public final ModelAssembly renderContext;
    public final String modelId;
    public final OrderedStringMap<String, ? extends AbstractTexture> textureMap;
    private final PlayerPreviewEntity modelHolder;
    private final TexturePreviewModel previewModel;
    private final boolean detached;
    private final List<IconButton> icons = new ArrayList<>();
    private IconButton hoveredIcon;
    private EditBox searchBox;
    private String currentAnimation = StringPool.EMPTY;

    private int previewLeft, previewTop, previewRight, previewBottom;

    private float yaw = 165.0f;
    private float pitch = -5.0f;
    private float zoom = 80.0f;
    private float offsetX = 0.0f;
    private float offsetY = -60.0f;
    private boolean showGround = true;

    private boolean draggingPreview;
    private int draggingButton = -1;

    public ModernPlayerTextureScreen(PlayerModelScreen parent, String modelId, ModelAssembly modelAssembly) {
        this(parent, modelId, modelAssembly, Component.translatable("gui.openysm_showcase.texture_screen.title"), false);
    }

    protected ModernPlayerTextureScreen(PlayerModelScreen parent, String modelId, ModelAssembly modelAssembly,
                                        Component title, boolean detached) {
        super(title, parent);
        this.detached = detached;
        this.renderContext = modelAssembly;
        this.modelId = modelId;
        this.textureMap = modelAssembly.getAnimationBundle().getTextures();
        this.modelHolder = new PlayerPreviewEntity();
        this.previewModel = new TexturePreviewModel(modelId, modelAssembly, detached);
    }

    @Override
    protected int computePanelWidth() {
        return Math.min(this.width - (detached && this.width < 440 ? 12 : 40), 780);
    }

    @Override
    protected int computePanelHeight() {
        return Math.min(this.height - (detached && this.height < 250 ? 12 : 40), 380);
    }

    @Override
    protected boolean shouldUseCompactTabs() {
        return this.width < 640;
    }

    @Override
    protected int computeRowAreaRight() {
        return panelRight - previewWidth() - 6;
    }

    private int previewWidth() {
        return compactTabs ? (detached ? Math.min(200, computePanelWidth() * 2 / 5) : 200) : 280;
    }

    @Override
    protected void registerGroups() {
        if (!textureMap.isEmpty()) {
            TextureGroup tg = new TextureGroup();
            tg.add(new TextureGrid(this));
            groups.add(tg);
        }
        Object2ReferenceMap<String, Animation> mainAnims = renderContext.getAnimationBundle().getMainAnimations();
        Map<String, List<String>> buckets = new LinkedHashMap<>();
        for (Map.Entry<String, Animation> e : mainAnims.entrySet()) {
            String name = e.getKey();
            if (name.startsWith("——")) continue;
            String key = e.getValue().sourceKey;
            if (key == null) key = "misc";
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(name);
        }
        List<String> sortedCats = new ArrayList<>(buckets.keySet());
        sortedCats.sort((a, b) -> {
            int ia = CATEGORY_ORDER.indexOf(a);
            int ib = CATEGORY_ORDER.indexOf(b);
            if (ia < 0) ia = Integer.MAX_VALUE;
            if (ib < 0) ib = Integer.MAX_VALUE;
            if (ia != ib) return Integer.compare(ia, ib);
            return a.compareTo(b);
        });
        for (String cat : sortedCats) {
            CategoryGroup g = new CategoryGroup(cat);
            for (String name : buckets.get(cat)) {
                g.add(new AnimationRow(0, 0, 0, 18, name, this));
            }
            groups.add(g);
        }
    }

    @Override
    protected void init() {
        super.init();
        removeWidget(applyBtn);
        removeWidget(undoBtn);
        removeWidget(cancelBtn);
        applyBtn.visible = false;
        undoBtn.visible = false;
        cancelBtn.visible = false;
        applyBtn.active = false;
        undoBtn.active = false;
        saveBtn.setMessage(Component.translatable("gui.openysm_showcase.config.done"));
        saveBtn.setX(panelRight - saveBtn.getWidth());

        previewLeft = panelRight - previewWidth();
        previewTop = rowAreaTop;
        previewRight = panelRight;
        previewBottom = panelBottom - 60;

        icons.clear();
        int iconY = panelTop;
        int iconX = panelRight - 18;
        icons.add(new IconButton(iconX, iconY, 18, 64, 16, () -> this.currentAnimation = "idle", Component.translatable("gui.openysm_showcase.model.stop")));
        iconX -= 20;
        icons.add(new IconButton(iconX, iconY, 18, 48, 16, this::resetView, Component.translatable("gui.openysm_showcase.model.reset")));
        iconX -= 20;
        icons.add(new IconButton(iconX, iconY, 18, 64, 0, () -> this.showGround = !this.showGround, Component.translatable("gui.openysm_showcase.model.ground")));

        int searchW = Mth.clamp(panelRight - panelLeft - 3 * 18 - 2 * 2 - 200, 80, 140);
        int searchX = iconX - 2 - searchW;
        String oldQuery = searchBox != null ? searchBox.getValue() : "";
        searchBox = new EditBox(this.font, searchX, iconY, searchW, 18, Component.translatable("gui.openysm_showcase.search.placeholder"));
        searchBox.setTextColor(0xFFFFFFFF);
        searchBox.setHint(Component.translatable("gui.openysm_showcase.search.placeholder"));
        searchBox.setMaxLength(64);
        searchBox.setValue(oldQuery);
        searchBox.setResponder(s -> applySearchFilter());
        addRenderableWidget(searchBox);
    }

    @Override
    protected void selectGroup(OptionGroup group) {
        super.selectGroup(group);
        applySearchFilter();
    }

    private void applySearchFilter() {
        if (activeGroup == null) return;
        String s = searchBox != null ? searchBox.getValue().toLowerCase().trim() : "";
        for (OptionRow<?> r : activeRows) r.closeOverlay();
        activeRows.clear();
        int rowY = rowAreaTop;
        int rowW = rowAreaRight - rowAreaLeft;
        for (OptionRow<?> template : activeGroup.getRows()) {
            if (!s.isEmpty() && template instanceof AnimationRow ar && !ar.matches(s)) continue;
            template.setX(rowAreaLeft);
            template.setY(rowY);
            template.setWidth(rowW);
            activeRows.add(template);
            rowY += template.getHeight() + 2;
        }
        rowContentHeight = rowY - rowAreaTop;
        maxRowScroll = Math.max(0, rowContentHeight - (rowAreaBottom - rowAreaTop));
        rowScrollOffset = Math.min(rowScrollOffset, maxRowScroll);
        rowScrollDisplay = Math.min(rowScrollDisplay, maxRowScroll);
    }

    private void resetView() {
        offsetX = 0.0f;
        offsetY = -60.0f;
        zoom = 80.0f;
        yaw = 165.0f;
        pitch = -5.0f;
    }

    public void selectAnimation(String name) {
        this.currentAnimation = name;
        if (!modelHolder.getAnimationStateMachine().isCurrentAnimation(name)) {
            modelHolder.getAnimationStateMachine().setCurrentAnimation(name);
        }
    }

    public String currentAnimation() {
        return currentAnimation;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) this.minecraft.gui.setScreen(parentScreen);
    }

    protected boolean isPreviewAvailable() {
        return previewModel.isAvailable();
    }

    @Override
    public void tick() {
        super.tick();
        if (!isPreviewAvailable()) onClose();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (!isPreviewAvailable()) return;
        hoveredIcon = null;
        for (IconButton btn : icons) {
            if (btn.contains(mouseX, mouseY)) {
                hoveredIcon = btn;
                break;
            }
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        for (IconButton btn : icons) drawIcon(g, btn);
    }

    private void drawIcon(GuiGraphicsExtractor g, IconButton btn) {
        boolean hover = btn == hoveredIcon;
        int bg = hover ? 0x90171717 : 0x90000000;
        g.fill(btn.x, btn.y, btn.x + btn.size, btn.y + btn.size, bg);
        int ix = btn.x + (btn.size - 16) / 2;
        int iy = btn.y + (btn.size - 16) / 2;
        g.blit(RenderPipelines.GUI_TEXTURED, ICON_TEXTURE, ix, iy, btn.u, btn.v, 16, 16, 256, 256);
    }

    @Override
    protected void collectBlurRegions(List<int[]> out) {
        out.add(new int[]{panelLeft, panelTop, panelRight - panelLeft, 18});
        int tabScroll = Math.round(tabScrollDisplay);
        for (TabButton tb : tabButtons) {
            if (compactTabs) {
                int x = tb.getX() - tabScroll;
                int xRight = x + tb.getWidth();
                int left = Math.max(x, tabAreaLeft);
                int right = Math.min(xRight, tabAreaRight);
                if (right > left) out.add(new int[]{left, tb.getY(), right - left, tb.getHeight()});
            } else {
                int y = tb.getY() - tabScroll;
                int yBot = y + tb.getHeight();
                int top = Math.max(y, tabAreaTop);
                int bot = Math.min(yBot, tabAreaBottom);
                if (bot > top) out.add(new int[]{tb.getX(), top, tb.getWidth(), bot - top});
            }
        }
        if (activeGroup instanceof TextureGroup && !activeRows.isEmpty() && activeRows.get(0) instanceof TextureGrid grid) {
            grid.collectBlurRegions(out, Math.round(rowScrollDisplay), rowAreaTop, rowAreaBottom);
        } else {
            int rowScroll = Math.round(rowScrollDisplay);
            for (OptionRow<?> row : activeRows) {
                int y = row.getY() - rowScroll;
                int yBot = y + row.getHeight();
                if (yBot <= rowAreaTop || y >= rowAreaBottom) continue;
                int top = Math.max(y, rowAreaTop);
                int bot = Math.min(yBot, rowAreaBottom);
                out.add(new int[]{row.getX(), top, row.getWidth(), bot - top});
            }
        }
        out.add(new int[]{previewLeft, previewTop, previewRight - previewLeft, previewBottom - previewTop});
        addFooterRect(out, applyBtn);
        addFooterRect(out, undoBtn);
        addFooterRect(out, saveBtn);
        addFooterRect(out, cancelBtn);
        for (IconButton btn : icons) {
            out.add(new int[]{btn.x, btn.y, btn.size, btn.size});
        }
        if (searchBox != null && searchBox.visible) {
            out.add(new int[]{searchBox.getX(), searchBox.getY(), searchBox.getWidth(), searchBox.getHeight()});
        }
        if (hoveredIcon != null || hoveredRow instanceof AnimationRow) {
            int descY = panelBottom - 32;
            out.add(new int[]{panelLeft, descY, panelRight - panelLeft, 28});
        }
    }

    private static void addFooterRect(List<int[]> out, FooterButton btn) {
        if (btn == null || !btn.visible) return;
        out.add(new int[]{btn.getX(), btn.getY(), btn.getWidth(), btn.getHeight()});
    }

    @Override
    protected void renderExtras(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(previewLeft, previewTop, previewRight, previewBottom, 0x66000000);
        renderPreview(g, partialTick);
    }

    @Override
    protected void renderDescription(GuiGraphicsExtractor g, int descY) {
        if (hoveredIcon != null) {
            g.fill(panelLeft, descY, panelRight, descY + 28, 0x80000000);
            g.text(this.font, hoveredIcon.tooltip, panelLeft + 6, descY + 10, -1, false);
            return;
        }
        if (hoveredRow instanceof AnimationRow row) {
            g.fill(panelLeft, descY, panelRight, descY + 28, 0x80000000);
            g.text(this.font, row.getMessage(), panelLeft + 6, descY + 4, -1, false);
            g.text(this.font, Component.literal(row.animKey).withStyle(ChatFormatting.GRAY), panelLeft + 6, descY + 16, 0xFFAAAAAA, false);
        }
    }

    private void renderPreview(GuiGraphicsExtractor g, float partialTick) {
        if (this.minecraft == null || this.minecraft.player == null) return;
        if (!modelHolder.getAnimationStateMachine().isCurrentAnimation(currentAnimation)) {
            modelHolder.getAnimationStateMachine().setCurrentAnimation(currentAnimation);
        }
        if (!detached && PlayerCapability.get(this.minecraft.player).isEmpty()) return;
        initTexturePreview(modelHolder, currentTextureName());
        float cx = (previewLeft + previewRight) / 2.0f + offsetX;
        int previewHeight = previewBottom - previewTop;
        float scale = detached ? Math.min(1.0f, previewHeight / 180.0f) : 1.0f;
        float cy = previewTop + previewHeight * 0.65f + offsetY * scale;
        ModelPreviewRenderer.submitTexturePreview(g, previewLeft, previewTop, previewRight, previewBottom,
                cx, cy, zoom * scale, pitch, yaw, modelHolder, showGround, partialTick);
    }

    public String currentTextureName() {
        var player = Minecraft.getInstance().player;
        return player == null ? StringPool.EMPTY
                : PlayerCapability.get(player).map(PlayerCapability::getCurrentTextureName).orElse(StringPool.EMPTY);
    }

    public void selectTexture(String name) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        PlayerCapability.get(player).ifPresent(cap -> {
            if (ShowcaseClient.texture(modelId, name)) return;
            cap.setCurrentTexture(name);
            if (YSMChannelClientImpl.isClientConnected() && !ClientOnlyMode.isForced() && !ClientModelCatalog.isLocalKey(modelId)) {
                YSMChannelClientImpl.sendToServer(new C2SRequestSwitchModelPacket(modelId, name));
                return;
            }
            cap.initModelWithTexture(modelId, name);
            ClientOnlySelection.save(modelId, name);
        });
    }

    public void initTexturePreview(PlayerPreviewEntity holder, String texture) {
        previewModel.bind(holder, texture);
    }

    public boolean isTextureSlotVisible(int top, int bottom) {
        return bottom > rowAreaTop + rowScrollDisplay && top < rowAreaBottom + rowScrollDisplay;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!isPreviewAvailable()) return false;
        if (event.button() == 0) {
            for (IconButton btn : icons) {
                if (btn.contains(event.x(), event.y())) {
                    btn.onPress.run();
                    return true;
                }
            }
        }
        if ((event.button() == 0 || event.button() == 1) && isInPreview(event.x(), event.y())) {
            draggingPreview = true;
            draggingButton = event.button();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingPreview && event.button() == draggingButton) {
            draggingPreview = false;
            draggingButton = -1;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        int button = event.button();
        if (draggingPreview && button == draggingButton) {
            if (button == 0) {
                yaw = (float) (yaw + dragX * 1.2);
                pitch = Mth.clamp((float) (pitch - dragY * 0.8), -90.0f, 90.0f);
            } else if (button == 1) {
                offsetX = (float) (offsetX + dragX);
                offsetY = (float) (offsetY + dragY);
            }
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (delta != 0.0 && isInPreview(mouseX, mouseY)) {
            zoom = Mth.clamp((float) (zoom * (1.0 + delta * 0.1)), 18.0f, 360.0f);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, delta);
    }

    private boolean isInPreview(double mouseX, double mouseY) {
        return mouseX >= previewLeft && mouseX < previewRight && mouseY >= previewTop && mouseY < previewBottom;
    }
}
