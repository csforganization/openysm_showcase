package org.openysm.showcase.client.gui;

import com.electronwill.nightconfig.core.io.WritingException;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.config.ExtraPlayerRenderConfig;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.LodStrength;
import org.openysm.showcase.config.LoadingStateConfig;
import org.openysm.showcase.internal.gui.Option;
import org.openysm.showcase.internal.gui.OptionGroup;
import org.openysm.showcase.internal.gui.OptionRow;
import org.openysm.showcase.internal.gui.OptionScreen;
import org.openysm.showcase.internal.gui.components.BooleanOptionRow;
import org.openysm.showcase.internal.gui.components.EnumOptionRow;
import org.openysm.showcase.internal.gui.components.IntegerOptionRow;
import org.openysm.showcase.internal.gui.components.SliderOptionRow;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

public class ExtraPlayerConfigScreen extends OptionScreen {
    private static final SystemToast.SystemToastId SAVE_FAILED = new SystemToast.SystemToastId();
    private List<OptionGroup> pendingGroups;
    private Option<Boolean> disableHud;
    private boolean hudWasDisabled;

    public ExtraPlayerConfigScreen(@Nullable PlayerModelScreen modelScreen) {
        super(Component.literal("OpenYSM"), modelScreen);
    }

    @Override
    protected void init() {
        super.init();
        int buttonWidth = Math.max(44, font.width(ExtraPlayerRenderScreen.HUD_TITLE) + 14);
        addRenderableWidget(Button.builder(ExtraPlayerRenderScreen.HUD_TITLE, button -> openHud())
                .bounds(panelRight - buttonWidth - 2, panelTop + 1, buttonWidth, 16).build());
    }

    private Stream<OptionRow<?>> rows() {
        return groups.stream().flatMap(group -> group.getRows().stream());
    }

    private static boolean hasValidDraft(OptionRow<?> row) {
        return !(row instanceof IntegerOptionRow integerRow) || integerRow.isValid();
    }

    @Override
    protected boolean canApply() {
        return rows().filter(OptionRow::isShown).allMatch(ExtraPlayerConfigScreen::hasValidDraft);
    }

    @Override
    protected boolean anyDirty() {
        return rows().filter(ExtraPlayerConfigScreen::hasValidDraft).anyMatch(row -> row.getOption().isDirty());
    }

    @Override
    protected boolean onApply() {
        if (!canApply()) return false;
        // A collapsed, unfinished number stays a draft, not a config value or an invisible save error.
        var options = rows().filter(ExtraPlayerConfigScreen::hasValidDraft).<Option<?>>map(OptionRow::getOption).toList();
        try {
            Option.applyAndSave(options, GeneralConfig::save);
            return true;
        } catch (WritingException failure) {
            OpenYsmShowcase.LOGGER.warn("Could not save client settings", failure);
            SystemToast.addOrUpdate(minecraft.gui.toastManager(), SAVE_FAILED,
                    Component.translatable("gui.openysm_showcase.config.save_failed"),
                    Component.translatable("gui.openysm_showcase.config.save_retry"));
            return false;
        }
    }

    @Override
    public void removed() {
        if (getFocused() instanceof IntegerOptionRow) clearFocus();
        super.removed();
    }

    private void openHud() {
        // OptionScreen rebuilds its widgets on return. Preserve settings drafts while its child is open.
        pendingGroups = List.copyOf(groups);
        hudWasDisabled = ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER.get();
        minecraft.gui.setScreen(new ExtraPlayerRenderScreen(this));
    }

    @Override
    protected void registerGroups() {
        if (pendingGroups != null) {
            groups.addAll(pendingGroups);
            pendingGroups = null;
            // Re-read the shared visibility setting if it was saved in the HUD editor.
            if (hudWasDisabled != ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER.get()) disableHud.undo();
            return;
        }
        OptionGroup general = new OptionGroup("general")
                .add(new SliderOptionRow(0, 0, 0, 22, Option.ofDouble("sound_volume", GeneralConfig.SOUND_VOLUME), 0.0d, 100.0d, 1.0d, "%"))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_self_model", GeneralConfig.DISABLE_SELF_MODEL)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_other_model", GeneralConfig.DISABLE_OTHER_MODEL)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_self_hands", GeneralConfig.DISABLE_SELF_HANDS)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("force_client_mode", GeneralConfig.FORCE_CLIENT_MODE)))
                .add(new SliderOptionRow(0, 0, 0, 22, Option.ofDouble("handshake_timeout", GeneralConfig.HANDSHAKE_TIMEOUT), 1.0d, 60.0d, 1.0d, "s"))
                .add(new SliderOptionRow(0, 0, 0, 22, Option.ofDouble("search_suggestion_count", GeneralConfig.SEARCH_SUGGESTION_COUNT), 1.0d, 30.0d, 1.0d, ""));

        disableHud = Option.ofBoolean("disable_player_render", ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER);
        OptionGroup rendering = new OptionGroup("rendering")
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("enable_first_person_appearance", GeneralConfig.ENABLE_FIRST_PERSON_APPEARANCE)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("hide_vanilla_elytra", GeneralConfig.HIDE_VANILLA_ELYTRA)))
                .add(new BooleanOptionRow(0, 0, 0, 22, disableHud))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_player_render_third_person", ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER_THIRD_PERSON)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_projectile_model", GeneralConfig.DISABLE_PROJECTILE_MODEL)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_vehicle_model", GeneralConfig.DISABLE_VEHICLE_MODEL)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_external_first_person_anim", GeneralConfig.DISABLE_EXTERNAL_FP_ANIM)));

        Component megabytes = Component.literal("MB");
        var lod = Option.ofBoolean("lod_optimization", GeneralConfig.LOD_OPTIMIZATION);
        BooleanSupplier showLod = lod::get;
        Component models = Component.translatable("gui.openysm_showcase.config.lod_models");
        Component blocks = Component.translatable("gui.openysm_showcase.config.lod_blocks");
        Component fps = Component.literal("FPS");
        OptionGroup performance = new OptionGroup("performance")
                .add(new IntegerOptionRow(0, 0, 0, 22, "showcase_model_memory", GeneralConfig.SHOWCASE_MODEL_MEMORY_MB,
                        megabytes, megabytes))
                .add(new IntegerOptionRow(0, 0, 0, 22, "showcase_cache_expiry", GeneralConfig.SHOWCASE_CACHE_EXPIRY_DAYS,
                        Component.translatable("gui.openysm_showcase.config.cache_days"),
                        Component.translatable("gui.openysm_showcase.config.cache_forever")))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("lazy_model_loading", GeneralConfig.LAZY_MODEL_LOADING)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("use_compatibility_renderer", GeneralConfig.USE_COMPATIBILITY_RENDERER)))
                .add(new BooleanOptionRow(0, 0, 0, 22, lod))
                .add(new EnumOptionRow<>(0, 0, 0, 22, Option.ofEnum("lod_strength", GeneralConfig.LOD_STRENGTH),
                        LodStrength.values(), value -> Component.translatable("gui.openysm_showcase.config.lod_strength."
                                + value.name().toLowerCase(java.util.Locale.ROOT))).visibleWhen(showLod))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("lod_crowd_trigger", GeneralConfig.LOD_CROWD_TRIGGER)).visibleWhen(showLod))
                .add(new IntegerOptionRow(0, 0, 0, 22, "lod_crowd_count", GeneralConfig.LOD_CROWD_COUNT, models, models).visibleWhen(showLod))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("lod_distance_trigger", GeneralConfig.LOD_DISTANCE_TRIGGER)).visibleWhen(showLod))
                .add(new IntegerOptionRow(0, 0, 0, 22, "lod_distance_blocks", GeneralConfig.LOD_DISTANCE_BLOCKS, blocks, blocks).visibleWhen(showLod))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("lod_fps_trigger", GeneralConfig.LOD_FPS_TRIGGER)).visibleWhen(showLod))
                .add(new IntegerOptionRow(0, 0, 0, 22, "lod_min_fps", GeneralConfig.LOD_MIN_FPS, fps, fps).visibleWhen(showLod));

        OptionGroup misc = new OptionGroup("misc")
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("print_animation_roulette_msg", GeneralConfig.PRINT_ANIMATION_ROULETTE_MSG)))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("disable_loading_state_screen", LoadingStateConfig.DISABLE_LOADING_STATE_SCREEN)))
                .add(new EnumOptionRow<>(0, 0, 0, 22, Option.ofEnum("loading_state_position", LoadingStateConfig.LOADING_STATE_POSITION), LoadingStateConfig.Position.values()))
                .add(new EnumOptionRow<>(0, 0, 0, 22, Option.ofEnum("roulette_settings_mode", GeneralConfig.ROULETTE_SETTINGS_MODE), GeneralConfig.RouletteSettingsMode.values()))
                .add(new EnumOptionRow<>(0, 0, 0, 22, Option.ofEnum("roulette_mode", GeneralConfig.ROULETTE_MODE), GeneralConfig.RouletteMode.values()))
                .add(new EnumOptionRow<>(0, 0, 0, 22, Option.ofEnum("texture_screen_mode", GeneralConfig.TEXTURE_SCREEN_MODE), GeneralConfig.TextureScreenMode.values()))
                .add(new EnumOptionRow<>(0, 0, 0, 22, Option.ofEnum("model_info_screen_mode", GeneralConfig.MODEL_INFO_SCREEN_MODE), GeneralConfig.ModelInfoScreenMode.values()))
                .add(new BooleanOptionRow(0, 0, 0, 22, Option.ofBoolean("blur_gui", GeneralConfig.BLUR_GUI)));

        groups.add(general);
        groups.add(rendering);
        groups.add(performance);
        groups.add(misc);
    }
}
