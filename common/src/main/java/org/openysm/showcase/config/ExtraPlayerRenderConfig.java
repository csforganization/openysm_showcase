package org.openysm.showcase.config;

import com.electronwill.nightconfig.core.io.WritingException;
import net.neoforged.neoforge.common.ModConfigSpec;

public class ExtraPlayerRenderConfig {
    public static final double MIN_SCALE = 8.0;
    public static final double MAX_SCALE = 360.0;
    public static final Settings DEFAULTS = new Settings(true, 10, 10, 40.0, 5.0);

    public static ModConfigSpec.BooleanValue DISABLE_PLAYER_RENDER;
    public static ModConfigSpec.BooleanValue DISABLE_PLAYER_RENDER_THIRD_PERSON;
    public static ModConfigSpec.IntValue PLAYER_POS_X;
    public static ModConfigSpec.IntValue PLAYER_POS_Y;
    public static ModConfigSpec.DoubleValue PLAYER_SCALE;
    public static ModConfigSpec.DoubleValue PLAYER_YAW_OFFSET;

    public static void define(ModConfigSpec.Builder builder) {
        builder.push("extra_player_render");
        builder.comment("Whether to hide the HUD player model");
        DISABLE_PLAYER_RENDER = builder.define("DisablePlayerRender", !DEFAULTS.shown());
        builder.comment("Hide the HUD model preview while in third person view");
        DISABLE_PLAYER_RENDER_THIRD_PERSON = builder.define("DisablePlayerRenderThirdPerson", false);
        builder.comment("Player position x in screen");
        PLAYER_POS_X = builder.defineInRange("PlayerPosX", DEFAULTS.x(), 0, Integer.MAX_VALUE);
        builder.comment("Player position y in screen");
        PLAYER_POS_Y = builder.defineInRange("PlayerPosY", DEFAULTS.y(), 0, Integer.MAX_VALUE);
        builder.comment("Player scale in screen");
        PLAYER_SCALE = builder.defineInRange("PlayerScale", DEFAULTS.scale(), MIN_SCALE, MAX_SCALE);
        builder.comment("Player yaw offset in screen");
        PLAYER_YAW_OFFSET = builder.defineInRange("PlayerYawOffset", DEFAULTS.yaw(), 0.0, Double.MAX_VALUE);
        builder.pop();
    }

    public static Settings read() {
        return new Settings(!DISABLE_PLAYER_RENDER.get(), PLAYER_POS_X.get(), PLAYER_POS_Y.get(),
                PLAYER_SCALE.get(), PLAYER_YAW_OFFSET.get());
    }

    public static void save(Settings settings) {
        Settings previous = read();
        setValues(new Settings(settings.shown(), settings.x(), settings.y(), settings.scale(), normalizeYaw(settings.yaw())));
        try {
            // All values share one spec. ConfigValue.set updates memory; save writes the spec once.
            DISABLE_PLAYER_RENDER.save();
        } catch (WritingException exception) {
            setValues(previous);
            throw exception;
        }
    }

    private static void setValues(Settings settings) {
        DISABLE_PLAYER_RENDER.set(!settings.shown());
        PLAYER_POS_X.set(settings.x());
        PLAYER_POS_Y.set(settings.y());
        PLAYER_SCALE.set(settings.scale());
        PLAYER_YAW_OFFSET.set(settings.yaw());
    }

    public static double normalizeYaw(double yaw) {
        if (!Double.isFinite(yaw)) return DEFAULTS.yaw();
        double wrapped = yaw % 360.0;
        return wrapped < 0.0 ? wrapped + 360.0 : wrapped + 0.0;
    }

    public static double maxVisibleScale(int width, int height) {
        return Math.max(0.0, Math.min(MAX_SCALE, Math.min(width, height / 2.0)));
    }

    public static Placement clampPlacement(int x, int y, double scale, int width, int height) {
        double requested = Double.isFinite(scale) ? Math.max(MIN_SCALE, scale) : DEFAULTS.scale();
        double visibleScale = Math.min(requested, maxVisibleScale(width, height));
        int maxX = Math.max(0, width - (int) Math.ceil(visibleScale));
        int maxY = Math.max(0, height - (int) Math.ceil(2.0 * visibleScale));
        return new Placement(Math.clamp(x, 0, maxX), Math.clamp(y, 0, maxY), visibleScale);
    }

    public record Settings(boolean shown, int x, int y, double scale, double yaw) {}

    /** The nominal paper-doll rectangle, independent of custom geometry beyond the avatar. */
    public record Placement(int x, int y, double scale) {
        public int right() { return x + (int) Math.ceil(scale); }
        public int bottom() { return y + (int) Math.ceil(2.0 * scale); }

        public boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < right() && mouseY >= y && mouseY < bottom();
        }
    }
}
