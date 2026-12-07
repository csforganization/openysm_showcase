package org.openysm.showcase.client.gui;

import org.openysm.showcase.NativeLibLoader;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.gui.button.*;
import org.openysm.showcase.client.input.PlayerModelToggleKey;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.resource.models.AuthorInfo;
import org.openysm.showcase.resource.models.Metadata;
import org.openysm.showcase.resource.models.ModelPackData;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.util.FileTypeUtil;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.mojang.blaze3d.platform.InputConstants;
import dev.architectury.platform.Platform;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import org.apache.commons.lang3.StringUtils;
import org.openysm.showcase.internal.pinyin.PinyinMatcher;

import java.util.*;

public class PlayerModelScreen extends Screen implements IGuiWidget {

    private static final String AUTHOR_SEARCH_PREFIX = "@";

    private static final String TAG_SEARCH_PREFIX = "#";

    private static final int SEARCH_WIDTH = 140;
    private static final int MANAGE_WIDTH = 68;
    private static final int MANAGE_GAP = 4;
    private static final String REFRESH_KEY = "gui.openysm_showcase.refresh_models";

    private final HashSet<String> hiddenModels;

    private final Map<String, ModelPackData> modelPackMap = Maps.newHashMap();

    private Map<String, ModelAssembly> filteredModels;

    private Map<String, ModelPackData> filteredPacks;

    private List<String> sortedModelKeys;

    private List<String> sortedPackKeys;

    private Set<String> collidingModelNames = Set.of();

    public int guiLeft;

    public int guiTop;

    private int maxPage;

    private EditBox searchBox;

    private FlatColorButton manageButton;
    private FlatColorButton refreshButton;
    private ClientModelManager.LocalRefreshStatus refreshStatus;

    private SearchSuggestions suggestions;

    private Category category;

    private static final PlayerPreviewEntity[] previewHolders = new PlayerPreviewEntity[10];

    private static final Object2IntMap<String> pageIndexMap = new Object2IntOpenHashMap();

    private static String currentPath = StringPool.EMPTY;

    static {
        for (int i = 0; i < previewHolders.length; i++) {
            previewHolders[i] = new PlayerPreviewEntity();
        }
    }

    public PlayerModelScreen() {
        super(Component.literal("YSM Player Model GUI"));
        this.hiddenModels = Sets.newHashSet();
        this.filteredModels = Maps.newHashMap();
        this.filteredPacks = Maps.newHashMap();
        this.category = Category.ALL;
        if (NetworkHandler.isClientConnected()) {
            this.hiddenModels.addAll(ServerConfig.CLIENT_NOT_DISPLAY_MODELS.get());
        }
    }

    public ModelButton createModelButton(int x, int y, boolean isAuthLocked, PlayerPreviewEntity previewEntity, ModelAssembly modelAssembly) {
        return new ModelButton(x, y, isAuthLocked, previewEntity, modelAssembly, previewEntity.getModelId());
    }

    public ModelButton createModelButton(int x, int y, boolean isAuthLocked, PlayerPreviewEntity previewEntity, ModelAssembly modelAssembly, String targetModelId) {
        return new ModelButton(x, y, isAuthLocked, previewEntity, modelAssembly, targetModelId);
    }

    public Screen createTextureScreen(PlayerModelScreen other, String str, ModelAssembly modelAssembly) {
        if (GeneralConfig.TEXTURE_SCREEN_MODE != null && GeneralConfig.TEXTURE_SCREEN_MODE.get() == GeneralConfig.TextureScreenMode.MODERN) {
            return new org.openysm.showcase.internal.gui.ModernPlayerTextureScreen(other, str, modelAssembly);
        }
        return new PlayerTextureScreen(other, str, modelAssembly);
    }

    public Screen createModelInfoScreen(PlayerModelScreen other, ModelAssembly modelAssembly) {
        if (GeneralConfig.MODEL_INFO_SCREEN_MODE != null && GeneralConfig.MODEL_INFO_SCREEN_MODE.get() == GeneralConfig.ModelInfoScreenMode.MODERN) {
            return new org.openysm.showcase.internal.gui.ModernModelInfoScreen(other, modelAssembly);
        }
        return new ModelInfoScreen(other, modelAssembly);
    }

    private static void ensurePackHierarchy(String str, Map<String, ModelPackData> map) {
        if (StringUtils.isBlank(str) || !str.contains("/")) {
            return;
        }
        String[] strArrSplit = str.split("/");
        StringBuilder sb = new StringBuilder();
        for (String str2 : strArrSplit) {
            if (!str2.isEmpty()) {
                sb.append(str2).append("/");
                String string = sb.toString();
                map.putIfAbsent(string, new ModelPackData(string, FileTypeUtil.getFinalPathSegment(string), StringPool.EMPTY, null, null));
            }
        }
    }

    private void rebuildPickerFolders(Set<String> modelIds) {
        this.modelPackMap.clear();
        this.modelPackMap.putAll(ClientModelManager.getModelPackMap());
        for (String id : modelIds) {
            ensurePackHierarchy(ClientModelCatalog.parentFolder(id), this.modelPackMap);
        }
    }

    private void refreshModelList() {
        String lowerCase;
        this.filteredModels = Maps.newHashMap();
        this.filteredPacks = Maps.newHashMap();
        if (this.minecraft == null || this.minecraft.player == null) {
            return;
        }
        LocalPlayer localPlayer = this.minecraft.player;
        var models = ClientModelManager.getModelAssemblyMap();
        rebuildPickerFolders(models.keySet());
        while (!currentPath.isEmpty() && !this.modelPackMap.containsKey(currentPath)) {
            currentPath = getParentPath(currentPath);
        }
        if (this.category == Category.ALL) {
            models.forEach((id, assembly) -> {
                if (ClientModelCatalog.displayPath(id).startsWith(currentPath)) this.filteredModels.put(id, assembly);
            });
            this.modelPackMap.forEach((path, pack) -> {
                if (path.startsWith(currentPath)) this.filteredPacks.put(path, pack);
            });
        }
        if (this.category == Category.AUTH) {
            Optional<AuthModelsCapability> authCap = AuthModelsCapability.get(localPlayer);
            boolean allowAll = ClientOnlyMode.isActive();
            for (Map.Entry<String, ModelAssembly> entry : models.entrySet()) {
                boolean owned = authCap.map(cap -> cap.containsModel(entry.getKey())).orElse(false);
                if (allowAll || owned || !entry.getValue().getTextureRegistry().isAuthModel()) {
                    this.filteredModels.put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (this.category == Category.STAR) {
            StarModelsCapability.get(localPlayer).ifPresent(cap2 -> {
                for (Map.Entry<String, ModelAssembly> entry : models.entrySet()) {
                    if (ClientModelManager.isFavorite(entry.getKey(), cap2::containsModel)) {
                        this.filteredModels.put(entry.getKey(), entry.getValue());
                    }
                }
            });
        }
        if (this.searchBox != null) {
            lowerCase = this.searchBox.getValue().toLowerCase(Locale.ENGLISH);
        } else {
            lowerCase = StringPool.EMPTY;
        }
        if (StringUtils.isBlank(lowerCase)) {
            this.filteredModels.entrySet().removeIf(entry -> {
                String id = entry.getKey();
                return isHidden(id) || (this.category != Category.STAR && !ClientModelCatalog.isDirectModel(currentPath, id));
            });
            this.filteredPacks.entrySet().removeIf(entry2 -> {
                return !isDirectChild(currentPath, entry2.getKey());
            });
        } else {
            String str = lowerCase;
            this.filteredModels.entrySet().removeIf(entry3 -> {
                String id = entry3.getKey();
                return isHidden(id) || shouldFilterModel(FileTypeUtil.getFinalPathSegment(ClientModelCatalog.displayPath(id)), entry3.getValue(), str);
            });
            String str2 = lowerCase;
            this.filteredPacks.entrySet().removeIf(entry4 -> {
                return shouldFilterPack(FileTypeUtil.getFinalPathSegment(entry4.getKey()), entry4.getValue(), str2);
            });
        }
        this.sortedModelKeys = Lists.newArrayList(this.filteredModels.keySet());
        this.sortedModelKeys.sort(Comparator.comparing(ClientModelCatalog::displayPath).thenComparing(Comparator.naturalOrder()));
        this.collidingModelNames = findCollidingModelNames();
        this.sortedPackKeys = Lists.newArrayList(this.filteredPacks.keySet());
        this.sortedPackKeys.sort((v0, v1) -> {
            return v0.compareTo(v1);
        });
        this.maxPage = ((this.filteredModels.size() + this.filteredPacks.size()) - 1) / 10;
    }

    private boolean isDirectChild(String str, String str2) {
        String strSubstring;
        int iIndexOf;
        if (str.equals(str2)) {
            return false;
        }
        if (!StringUtils.isBlank(str)) {
            return str2.startsWith(str) && (iIndexOf = (strSubstring = str2.substring(str.length())).indexOf(47)) == strSubstring.length() - 1 && strSubstring.lastIndexOf(47) == iIndexOf;
        }
        int iIndexOf2 = str2.indexOf(47);
        return iIndexOf2 == str2.length() - 1 && str2.lastIndexOf(47) == iIndexOf2;
    }

    private boolean shouldFilterPack(String str, ModelPackData packData, String str2) {
        if (StringUtils.isBlank(str2)) {
            return false;
        }
        if (str2.startsWith(TAG_SEARCH_PREFIX)) {
            str2 = str2.substring(TAG_SEARCH_PREFIX.length());
        }
        if (PinyinMatcher.contains(str, str2)) {
            return false;
        }
        if (packData.getTranslations() != null) {
            if (PinyinMatcher.contains(ModelMetadataPresenter.getLocalizedString(packData, "name", packData.getName()), str2)) {
                return false;
            }
            String str3 = packData.getDescription();
            return str3 == null || !PinyinMatcher.contains(ModelMetadataPresenter.getLocalizedString(packData, "description", str3), str2);
        }
        return true;
    }

    private static String modelName(String id) {
        return FileTypeUtil.getNameWithoutArchiveExtension(ClientModelCatalog.displayPath(id));
    }

    private boolean isHidden(String id) {
        // Server list settings do not hide the owner's similarly named local file.
        return ServerModelManager.isBundledPickerHidden(id) || !ClientModelCatalog.isLocalKey(id)
                && this.hiddenModels.contains(FileTypeUtil.getFinalPathSegment(ClientModelCatalog.displayPath(id)));
    }

    private Set<String> findCollidingModelNames() {
        Set<String> local = new HashSet<>();
        Set<String> directory = new HashSet<>();
        Set<String> builtin = new HashSet<>();
        for (String id : this.filteredModels.keySet()) {
            if (BundledModels.contains(id)) builtin.add(modelName(id));
            else if (ClientModelCatalog.isLocalKey(id)) local.add(modelName(id));
            else directory.add(modelName(id));
        }
        Set<String> colliding = new HashSet<>(local);
        colliding.retainAll(directory);
        local.addAll(directory);
        builtin.retainAll(local);
        colliding.addAll(builtin);
        return colliding;
    }

    private boolean shouldFilterModel(String str, ModelAssembly modelAssembly, String str2) {
        if (StringUtils.isBlank(str2)) {
            return false;
        }
        if (str2.startsWith(TAG_SEARCH_PREFIX)) {
            return true;
        }
        if (str2.startsWith(AUTHOR_SEARCH_PREFIX)) {
            String strSubstring = str2.substring(AUTHOR_SEARCH_PREFIX.length());
            Metadata metadata2 = modelAssembly.getModelData().getExtraInfo();
            if (metadata2 != null) {
                return matchesAuthorSearch(modelAssembly, strSubstring, metadata2);
            }
            return true;
        }
        if (PinyinMatcher.contains(str, str2)) {
            return false;
        }
        Metadata metadata3 = modelAssembly.getModelData().getExtraInfo();
        if (metadata3 != null) {
            if (PinyinMatcher.contains(ModelMetadataPresenter.getLocalizedModelString(modelAssembly, "metadata.name", metadata3.getName()), str2) || PinyinMatcher.contains(ModelMetadataPresenter.getLocalizedModelString(modelAssembly, "metadata.tips", metadata3.getTips()), str2)) {
                return false;
            }
            return matchesAuthorSearch(modelAssembly, str2, metadata3);
        }
        return true;
    }

    public String getParentPath(String str) {
        if (str == null || str.isEmpty()) {
            return StringPool.EMPTY;
        }
        String strSubstring = str.endsWith("/") ? str.substring(0, str.length() - 1) : str;
        int iLastIndexOf = strSubstring.lastIndexOf(47);
        if (iLastIndexOf < 0) {
            return StringPool.EMPTY;
        }
        return strSubstring.substring(0, iLastIndexOf + 1);
    }

    private boolean matchesAuthorSearch(ModelAssembly modelAssembly, String str, Metadata metadata2) {
        int i = 0;
        Iterator<AuthorInfo> it = metadata2.getAuthors().iterator();
        while (it.hasNext()) {
            if (PinyinMatcher.contains(ModelMetadataPresenter.getLocalizedModelString(modelAssembly, "metadata.authors.%d.name".formatted(Integer.valueOf(i)), it.next().getName()), str)) {
                return false;
            }
            i++;
        }
        return true;
    }

    public void init() {
        ClientModelManager.registerGuiWidget(this);
        clearWidgets();
        boolean showDirectoryFilter = hasRestrictedDirectoryModels();
        if (!showDirectoryFilter && this.category == Category.AUTH) this.category = Category.ALL;
        refreshModelList();
        if (getCurrentPage() > this.maxPage) {
            setCurrentPage(this.maxPage);
        }
        this.guiLeft = (this.width - 420) / 2;
        this.guiTop = Math.max(0, (this.height - 235) / 2);
        String value = StringPool.EMPTY;
        boolean zIsFocused = false;
        if (this.searchBox != null) {
            value = this.searchBox.getValue();
            zIsFocused = this.searchBox.isFocused();
        }
        this.searchBox = new EditBox(Minecraft.getInstance().font, this.guiLeft + 144, this.guiTop + 6, SEARCH_WIDTH, 16, Component.literal("YSM Search Box"));
        this.searchBox.setValue(value);
        this.searchBox.setTextColor(0xFFF3EEE0);
        this.searchBox.moveCursorToEnd(false);
        addWidget(this.searchBox);
        if (zIsFocused) setFocused(this.searchBox);
        Component manageTitle = ShowcaseModeScreen.text("admin.title");
        this.manageButton = addRenderableWidget(new FlatColorButton(
                this.searchBox.getRight() - MANAGE_WIDTH, this.guiTop + 5, MANAGE_WIDTH, 18, manageTitle, button -> {
                    if (ShowcaseModeScreen.canManage()) minecraft.gui.setScreen(new ShowcaseAdminScreen(this));
                }));
        this.manageButton.setTooltip(Tooltip.create(manageTitle));
        updateManageButton();
        this.suggestions = new SearchSuggestions(this.font, this.searchBox, this.modelPackMap, this.suggestions);
        this.suggestions.refresh();
        addRenderableWidget(new IconButton(this.guiLeft + 5, this.guiTop + 5, 20, 20, 80, 16, button -> {
            if (Minecraft.getInstance().player != null) {
                PlayerCapability.get(Minecraft.getInstance().player).ifPresent(cap -> {
                    ModelAssembly modelAssembly = cap.getModelAssembly();
                    if (modelAssembly != null && modelAssembly.getModelData().getExtraInfo() != null) {
                        Minecraft.getInstance().gui.setScreen(createModelInfoScreen(this, modelAssembly));
                    }
                });
            }
        })).setTooltipText("gui.openysm_showcase.model.info");
        addRenderableWidget(new IconButton(this.guiLeft + 28, this.guiTop + 5, 79, 20, 32, 16, button2 -> {
            if (Minecraft.getInstance().player != null) {
                PlayerCapability.get(Minecraft.getInstance().player).ifPresent(cap -> {
                    var model = cap.getModelAssembly();
                    if (model != null) Minecraft.getInstance().gui.setScreen(createTextureScreen(this, cap.getModelId(), model));
                });
            }
        }).setTooltipText("gui.openysm_showcase.model.texture"));
        addRenderableWidget(new ModIconButton(this.guiLeft + 110, this.guiTop + 5));
        if (StringUtils.isNotBlank(currentPath)) {
            addRenderableWidget(new IconButton(this.guiLeft + 110, this.guiTop + 27, 20, 20, 0, 32, button3 -> {
                navigateUp();
            }).setTooltipText("gui.back"));
        }
        addRenderableWidget(Checkbox.builder(Component.translatable("gui.openysm_showcase.show_model_id_first"), this.font)
                .pos(this.guiLeft + 5, this.guiTop - 22).selected(GeneralConfig.SHOW_MODEL_ID_FIRST.get())
                .onValueChange((widget, selected) -> {
                    GeneralConfig.SHOW_MODEL_ID_FIRST.set(selected);
                    GeneralConfig.SHOW_MODEL_ID_FIRST.save();
                }).build());
        addRenderableWidget(new IconButton(this.guiLeft + 328, this.guiTop + 5, 18, 18, 32, 0, button4 -> {
            if (this.category != Category.ALL) {
                this.category = Category.ALL;
                resetCurrentPage();
                init();
            }
        }).setTooltipText("gui.openysm_showcase.all_models"));
        if (showDirectoryFilter) {
            addRenderableWidget(new IconButton(this.guiLeft + 308, this.guiTop + 5, 18, 18, 48, 0, button5 -> {
                if (this.category != Category.AUTH) {
                    this.category = Category.AUTH;
                    resetCurrentPage();
                    init();
                }
            }).setTooltipText("gui.openysm_showcase.auth_models"));
        }
        addRenderableWidget(new IconButton(this.guiLeft + 288, this.guiTop + 5, 18, 18, 0, 0, button6 -> {
            if (this.category != Category.STAR) {
                this.category = Category.STAR;
                resetCurrentPage();
                init();
            }
        }).setTooltipText("gui.openysm_showcase.star_models"));
        addRenderableWidget(new IconButton(this.guiLeft + 397, this.guiTop + 5, 18, 18, 16, 16, button7 -> {
            Minecraft.getInstance().gui.setScreen(new ExtraPlayerConfigScreen(this));
        }).setTooltipText("gui.openysm_showcase.config"));
        addRenderableWidget(new IconButton(this.guiLeft + 377, this.guiTop + 5, 18, 18, 0, 16, button -> {
            Minecraft.getInstance().gui.setScreen(new ShowcaseModeScreen(this));
        }).setTooltipText("gui.openysm_showcase.showcase.title"));
        addRenderableWidget(new IconButton(this.guiLeft + 357, this.guiTop + 5, 18, 18, 80, 0, button9 -> {
            Minecraft.getInstance().gui.setScreen(new OpenModelFolderScreen(this));
        }).setTooltipText("gui.openysm_showcase.open_model_folder.open"));
        this.refreshButton = addRenderableWidget(new FlatColorButton(this.guiLeft + 143, this.guiTop + 215, 51, 14,
                Component.translatable(REFRESH_KEY), button -> {
                    ClientModelManager.refreshLocalModels();
                    updateRefreshButton();
                }));
        this.refreshStatus = null;
        updateRefreshButton();
        addRenderableWidget(new FlatColorButton(this.guiLeft + 198, this.guiTop + 215, 52, 14, Component.translatable("gui.openysm_showcase.pre_page"), button10 -> {
            int currentPage = getCurrentPage();
            if (currentPage > 0) {
                setCurrentPage(currentPage - 1);
                init();
            }
        }));
        addRenderableWidget(new FlatColorButton(this.guiLeft + 308, this.guiTop + 215, 52, 14, Component.translatable("gui.openysm_showcase.next_page"), button11 -> {
            int currentPage = getCurrentPage();
            if (currentPage < this.maxPage) {
                setCurrentPage(currentPage + 1);
                init();
            }
        }));
        if (this.minecraft == null || this.minecraft.player == null) {
            return;
        }
        Optional<AuthModelsCapability> capability = AuthModelsCapability.get(this.minecraft.player);
        for (int i = 0; i < 10; i++) {
            int slotIndex = i + (getCurrentPage() * 10);
            int slotX = this.guiLeft + 143 + (55 * (i % 5));
            int slotY = this.guiTop + 28 + (93 * (i / 5));
            if (slotIndex < this.sortedPackKeys.size()) {
                String str = this.sortedPackKeys.get(slotIndex);
                getPackData(str).ifPresent(value2 -> {
                    addRenderableWidget(new PackIconButton(slotX, slotY, 52, 90, value2, button12 -> {
                        currentPath = str;
                        clearSearch();
                        resetCurrentPage();
                        init();
                    }));
                });
            }
            int size = slotIndex - this.sortedPackKeys.size();
            if (0 <= size && size < this.sortedModelKeys.size()) {
                String str2 = this.sortedModelKeys.get(size);
                PlayerPreviewEntity previewEntity = previewHolders[i];
                previewEntity.resetModel();
                ModelAssembly modelAssembly2 = this.filteredModels.get(str2);
                if (modelAssembly2 != null) {
                    boolean isAuthLocked = !ClientOnlyMode.isActive() && !ClientModelCatalog.isLocalKey(str2)
                            && modelAssembly2.getTextureRegistry().isAuthModel()
                            && capability.map(cap -> !cap.getAuthModels().contains(str2)).orElse(true);
                    if (!ClientModelManager.isModelPending(str2)) {
                        previewEntity.initModelWithTexture(str2, modelAssembly2.getAnimationBundle().getDefaultTextureName());
                        previewEntity.getAnimationStateMachine().setCurrentAnimation(modelAssembly2.getModelData().getModelProperties().getPreviewAnimation());
                    }
                    ModelButton button = createModelButton(slotX, slotY, isAuthLocked, previewEntity, modelAssembly2, str2);
                    if (this.collidingModelNames.contains(modelName(str2))) {
                        button.showSourceInTooltip();
                    }
                    addRenderableWidget(button);
                }
            }
        }
    }

    @Override
    public void tick() {
        updateManageButton();
        updateRefreshButton();
    }

    private void updateRefreshButton() {
        var status = ClientModelManager.getLocalRefreshStatus();
        if (status == this.refreshStatus) return;
        this.refreshStatus = status;
        this.refreshButton.active = status != ClientModelManager.LocalRefreshStatus.SCANNING;
        this.refreshButton.setTooltip(Tooltip.create(Component.translatable(REFRESH_KEY + "." + switch (status) {
            case IDLE -> "tip";
            case SCANNING -> "scanning_tip";
            case COMPLETE -> "complete_tip";
            case PARTIAL -> "partial_tip";
            case FAILED -> "failed_tip";
        })));
    }

    @Override
    public void removed() {
        ClientModelManager.unregisterGuiWidget(this);
        super.removed();
    }

    private void updateManageButton() {
        boolean permitted = ShowcaseModeScreen.canManage();
        this.manageButton.visible = permitted;
        this.manageButton.active = permitted;
        if (!permitted && getFocused() == this.manageButton) setFocused(null);

        int searchWidth = permitted ? SEARCH_WIDTH - MANAGE_WIDTH - MANAGE_GAP : SEARCH_WIDTH;
        if (this.searchBox.getWidth() != searchWidth) {
            this.searchBox.setWidth(searchWidth);
            this.searchBox.setCursorPosition(this.searchBox.getCursorPosition());
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(this.guiLeft, this.guiTop, this.guiLeft + 135, this.guiTop + 235, -14540254);
        guiGraphics.fill(this.guiLeft + 138, this.guiTop, this.guiLeft + 420, this.guiTop + 235, -14540254);
        guiGraphics.fill(this.guiLeft + 351, this.guiTop + 7, this.guiLeft + 352, this.guiTop + 21, -790560);
        this.searchBox.extractRenderState(guiGraphics, mouseX, mouseY, partialTick);
        renderModelPreview(guiGraphics, mouseX, mouseY, partialTick);
        renderPublicationStatus(guiGraphics);
        if (this.searchBox.getValue().isEmpty() && !this.searchBox.isFocused()) {
            int x = this.searchBox.getX() + 4;
            int y = this.searchBox.getY() + 4;
            guiGraphics.enableScissor(x, this.searchBox.getY(), this.searchBox.getRight() - 4, this.searchBox.getBottom());
            guiGraphics.text(this.font, Component.translatable("gui.openysm_showcase.search").withStyle(ChatFormatting.ITALIC), x, y, 0xFF777777);
            guiGraphics.disableScissor();
        }
        String page = String.format("%d/%d", getCurrentPage() + 1, maxPage + 1);
        guiGraphics.centeredText(this.font, page, this.guiLeft + 138 + 141, this.guiTop + 219, 0xFFF3EEE0);
        boolean useSimd = NativeLibLoader.isLoaded() && !GeneralConfig.USE_COMPATIBILITY_RENDERER.get();
        String version = Platform.getMod(OpenYsmShowcase.MOD_ID).getVersion();
        Component versionLabel = Component.literal(version + " (")
                .append(Component.literal(useSimd ? "SIMD" : "Java")
                        .withStyle(useSimd ? ChatFormatting.GREEN : ChatFormatting.YELLOW))
                .append(useSimd ? ")" : " fallback)");
        guiGraphics.text(this.font, versionLabel, this.guiLeft + 2, this.guiTop + 226, 0xFF555555);
        renderBreadcrumb(guiGraphics, mouseX, mouseY);
        if (this.refreshStatus != ClientModelManager.LocalRefreshStatus.IDLE) {
            guiGraphics.enableScissor(this.guiLeft + 362, this.guiTop + 215, this.guiLeft + 418, this.guiTop + 229);
            guiGraphics.centeredText(this.font, Component.translatable(REFRESH_KEY + "." + switch (this.refreshStatus) {
                case SCANNING -> "scanning";
                case COMPLETE -> "complete";
                case PARTIAL -> "partial";
                case FAILED -> "failed";
                case IDLE -> throw new IllegalStateException("No refresh status to display");
            }), this.guiLeft + 390, this.guiTop + 219, 0xFFF3EEE0);
            guiGraphics.disableScissor();
        } else {
            renderSyncStatus(guiGraphics);
        }
        boolean occluded = this.suggestions != null && this.suggestions.isOccluding(mouseX, mouseY);
        int hoverX = occluded ? -1000 : mouseX;
        int hoverY = occluded ? -1000 : mouseY;
        super.extractRenderState(guiGraphics, hoverX, hoverY, partialTick);
        for (var widget : children()) {
            if (widget instanceof IconButton icon) icon.renderTooltip(guiGraphics, this, hoverX, hoverY);
            else if (widget instanceof ModelButton model) model.renderTooltip(guiGraphics, this, hoverX, hoverY);
            else if (widget instanceof PackIconButton pack) pack.renderDescription(guiGraphics, this, hoverX, hoverY);
        }
        if (this.suggestions != null) this.suggestions.render(guiGraphics);
        if (this.searchBox.isHovered() && (this.suggestions == null || !this.suggestions.isVisible())) {
            guiGraphics.setTooltipForNextFrame(this.font, Component.translatable("gui.openysm_showcase.search.tip").withStyle(ChatFormatting.GRAY), mouseX, mouseY);
        }
    }

    private List<BreadcrumbSegment> buildBreadcrumb() {
        List<BreadcrumbSegment> segments = Lists.newArrayList();
        if (StringUtils.isBlank(currentPath)) {
            return segments;
        }
        int x = this.guiLeft + 142;
        int y = this.guiTop - 12;
        segments.add(new BreadcrumbSegment("📂", StringPool.EMPTY, x, y, this.font.width("📂")));
        x += this.font.width("📂 ");
        StringBuilder path = new StringBuilder();
        for (String part : currentPath.split("/")) {
            if (part.isEmpty()) {
                continue;
            }
            path.append(part).append("/");
            int width = this.font.width(part);
            segments.add(new BreadcrumbSegment(part, path.toString(), x, y, width));
            x += width;
            x += this.font.width(" / ");
        }
        return segments;
    }

    private void renderBreadcrumb(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY) {
        List<BreadcrumbSegment> segments = buildBreadcrumb();
        for (int i = 0; i < segments.size(); i++) {
            BreadcrumbSegment segment = segments.get(i);
            boolean hovered = segment.isClickable() && segment.contains(mouseX, mouseY);
            guiGraphics.text(this.font, segment.label, segment.x, segment.y, hovered ? 0xFFFFFF60 : 0xFFF3EEE0);
            if (hovered) {
                guiGraphics.fill(segment.x, segment.y + 9, segment.x + segment.width, segment.y + 10, 0xFFFFFF60);
            }
            if (i > 0 && i < segments.size() - 1) {
                guiGraphics.text(this.font, "/", segment.x + segment.width + this.font.width(" "), segment.y, 0xFF777777);
            }
        }
    }

    private void clearSearch() {
        if (this.searchBox != null) {
            this.searchBox.setValue(StringPool.EMPTY);
            this.searchBox.setFocused(false);
        }
        if (this.suggestions != null) {
            this.suggestions.suppress();
        }
    }

    private void navigateToSuggestedPack() {
        if (this.suggestions == null) {
            return;
        }
        String packPath = this.suggestions.consumePendingPackPath();
        if (packPath != null) {
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            currentPath = packPath;
            clearSearch();
        }
    }

    private boolean breadcrumbClicked(double mouseX, double mouseY) {
        for (BreadcrumbSegment segment : buildBreadcrumb()) {
            if (segment.isClickable() && segment.contains(mouseX, mouseY) && !segment.targetPath.equals(currentPath)) {
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
                currentPath = segment.targetPath;
                resetCurrentPage();
                init();
                return true;
            }
        }
        return false;
    }

    private static final class BreadcrumbSegment {
        private final String label;
        private final String targetPath;
        private final int x;
        private final int y;
        private final int width;

        private BreadcrumbSegment(String label, String targetPath, int x, int y, int width) {
            this.label = label;
            this.targetPath = targetPath;
            this.x = x;
            this.y = y;
            this.width = width;
        }

        private boolean isClickable() {
            return !this.targetPath.isEmpty() && !this.targetPath.equals(currentPath);
        }

        private boolean contains(double mouseX, double mouseY) {
            return mouseX >= this.x && mouseX <= this.x + this.width && mouseY >= this.y && mouseY <= this.y + 9;
        }
    }

    private static boolean hasRestrictedDirectoryModels() {
        return !ClientOnlyMode.isActive() && ClientModelManager.getModelAssemblyMap().entrySet().stream()
                .anyMatch(entry -> !ClientModelManager.hasLocalShowcaseSource(entry.getKey())
                        && entry.getValue().getTextureRegistry().isAuthModel());
    }

    private void renderPublicationStatus(GuiGraphicsExtractor graphics) {
        String code = ShowcaseClient.publicationStatus();
        if (code.isEmpty()) return;
        int boxWidth = Math.min(127, Math.max(1, this.width - 8));
        int left = Math.max(4, this.guiLeft + 4);
        int bottom = this.guiTop + 201;
        var lines = this.font.split(ShowcaseModeScreen.status(code), Math.max(1, boxWidth - 8));
        int lineHeight = this.font.lineHeight + 1;
        int top = bottom - lines.size() * lineHeight - 8;
        graphics.nextStratum();
        graphics.fill(left, top, left + boxWidth, bottom, 0xE62A2A2A);
        int y = top + 4;
        for (var line : lines) {
            graphics.text(this.font, line, left + 4, y, 0xFFF3EFE0);
            y += lineHeight;
        }
    }

    private void renderSyncStatus(GuiGraphicsExtractor guiGraphics) {
        MutableComponent mutableComponentLiteral;
        ClientModelManager.SyncStatus currentState = ClientModelManager.getSyncStatus();
        switch (currentState.getCurrentState()) {
            case WAITING:
                mutableComponentLiteral = Component.translatable("gui.openysm_showcase.sync_hint.waiting");
                break;
            case LOADING:
                mutableComponentLiteral = Component.translatable("gui.openysm_showcase.sync_hint.loading");
                break;
            case PREPARING:
                mutableComponentLiteral = Component.translatable("gui.openysm_showcase.sync_hint.preparing");
                break;
            case SYNCING:
                if (currentState.getSyncedModels() == 0) {
                    mutableComponentLiteral = Component.translatable("gui.openysm_showcase.sync_hint.syncing");
                    break;
                } else {
                    mutableComponentLiteral = Component.literal(String.format("%s/%s", currentState.getSyncedModels(), currentState.getTotalModels()));
                    break;
                }
            default:
                return;
        }
        int iWidth = (this.guiLeft + 414) - this.font.width(mutableComponentLiteral);
        int i = this.guiTop + 215;
        Objects.requireNonNull(this.font);
        guiGraphics.text(this.font, mutableComponentLiteral, iWidth, i + Math.round((14 - 9) / 2.0f), 0xFF555555);
    }

    public void renderModelPreview(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick) {
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (localPlayer != null) {
            ModelPreviewRenderer.submitCurrentPlayerPreview(guiGraphics, this.guiLeft + 5, this.guiTop + 29,
                    this.guiLeft + 130, this.guiTop + 200, 70, mouseX, mouseY, localPlayer, partialTick);
            PlayerCapability.get(localPlayer).ifPresent(cap -> {
                List<FormattedCharSequence> listSplit = this.font.split(FormattedText.of(ClientModelManager.getModelContext(cap.getModelId()).map(it -> {
                    Metadata metadata2 = it.getModelData().getExtraInfo();
                    if (metadata2 != null) {
                        return ModelMetadataPresenter.getLocalizedModelString(it, "metadata.name", metadata2.getName());
                    }
                    return StringPool.EMPTY;
                }).filter(charSequence -> {
                    return StringUtils.isNoneBlank(charSequence);
                }).orElse(modelName(cap.getModelId()))), 125);
                int lineY = this.guiTop + 205;
                for (FormattedCharSequence formattedCharSequence : listSplit) {
                    guiGraphics.text(this.font, formattedCharSequence, this.guiLeft + ((135 - this.font.width(formattedCharSequence)) / 2), lineY, 0xFFF3EFE0);
                    lineY += 10;
                }
            });
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x(), mouseY = event.y();
        int button = event.button();
        if (button == 0 && this.suggestions != null && this.suggestions.mouseClicked(mouseX, mouseY)) {
            navigateToSuggestedPack();
            resetCurrentPage();
            init();
            return true;
        }
        if (button == 0 && breadcrumbClicked(mouseX, mouseY)) return true;
        if (this.searchBox.mouseClicked(event, doubleClick)) {
            setFocused(this.searchBox);
            setDragging(true);
            return true;
        }
        if (this.searchBox.isFocused()) {
            setFocused(null);
            this.searchBox.setFocused(false);
            if (this.suggestions != null) this.suggestions.suppress();
        }
        boolean consumed = super.mouseClicked(event, doubleClick);
        if (!consumed && button == 1 && StringUtils.isNotBlank(currentPath)) {
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            navigateUp();
            return true;
        }
        return consumed;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (this.searchBox == null) return false;
        String value = this.searchBox.getValue();
        if (!this.searchBox.charTyped(event)) return false;
        if (!Objects.equals(value, this.searchBox.getValue())) {
            resetCurrentPage();
            init();
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int keyCode = event.key();
        if (handleToggleKey(event)) return true;
        if (keyCode == InputConstants.KEY_F && Minecraft.getInstance().hasControlDown()) {
            toggleSearchFocus();
            return true;
        }
        if (this.searchBox.isFocused() && this.suggestions != null && this.suggestions.keyPressed(keyCode)) {
            navigateToSuggestedPack();
            resetCurrentPage();
            init();
            return true;
        }
        if (InputConstants.getKey(event).getNumericKeyValue().isPresent()) return true;
        String value = this.searchBox.getValue();
        if (!this.searchBox.keyPressed(event)) {
            return (this.searchBox.isFocused() && this.searchBox.visible && keyCode != 256) || super.keyPressed(event);
        }
        if (!Objects.equals(value, this.searchBox.getValue())) {
            resetCurrentPage();
            init();
        }
        return true;
    }

    private void toggleSearchFocus() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
        if (this.searchBox.isFocused()) {
            clearSearch();
            resetCurrentPage();
            init();
            return;
        }
        setFocused(this.searchBox);
        this.searchBox.setFocused(true);
        this.searchBox.moveCursorToEnd(false);
    }

    private boolean handleToggleKey(KeyEvent event) {
        if (PlayerModelToggleKey.KEY_MAPPING.matches(event) && !this.searchBox.isFocused()) {
            onClose();
            return true;
        }
        return false;
    }

    public void insertText(String text, boolean overwrite) {
        if (overwrite) {
            this.searchBox.setValue(text);
        } else {
            this.searchBox.insertText(text);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (this.minecraft == null) {
            return false;
        }
        if (this.suggestions != null && this.suggestions.mouseScrolled(mouseX, mouseY, delta)) {
            return true;
        }
        if (delta != 0.0d && isInModelArea(mouseX, mouseY)) {
            return handleScrollPage(delta);
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, delta);
    }

    private boolean isInModelArea(double mouseX, double mouseY) {
        return ((((double) (this.guiLeft + 143)) > mouseX ? 1 : (((double) (this.guiLeft + 143)) == mouseX ? 0 : -1)) < 0 && (mouseX > ((double) (this.guiLeft + 430)) ? 1 : (mouseX == ((double) (this.guiLeft + 430)) ? 0 : -1)) < 0) && ((((double) (this.guiTop + 25)) > mouseY ? 1 : (((double) (this.guiTop + 25)) == mouseY ? 0 : -1)) < 0 && (mouseY > ((double) (this.guiTop + 235)) ? 1 : (mouseY == ((double) (this.guiTop + 235)) ? 0 : -1)) < 0);
    }

    private void navigateUp() {
        String str2 = getParentPath(currentPath);
        if (!currentPath.equals(str2)) {
            String str = currentPath;
            currentPath = str2;
            pageIndexMap.removeInt(str);
            init();
        }
    }

    private boolean handleScrollPage(double delta) {
        int currentPage = getCurrentPage();
        if (delta > 0.0d && currentPage > 0) {
            setCurrentPage(currentPage - 1);
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            init();
        }
        if (delta < 0.0d && currentPage < this.maxPage) {
            setCurrentPage(currentPage + 1);
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
            init();
            return true;
        }
        return true;
    }

    public int getCurrentPage() {
        return pageIndexMap.getOrDefault(currentPath, 0);
    }

    public void setCurrentPage(int i) {
        pageIndexMap.put(currentPath, i);
    }

    public void resetCurrentPage() {
        pageIndexMap.put(currentPath, 0);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onModelsLoaded(Map<String, ModelAssembly> map) {
        init();
    }

    @Override
    public void onModelsUpdated(Map<String, ModelAssembly> map) {
        init();
    }

    private Optional<ModelPackData> getPackData(String str) {
        return Optional.ofNullable(this.modelPackMap.get(str));
    }

    private enum Category {
        ALL,
        AUTH,
        STAR
    }
}