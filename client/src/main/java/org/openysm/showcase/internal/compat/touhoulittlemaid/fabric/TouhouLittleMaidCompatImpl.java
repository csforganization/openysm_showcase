package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric;

import org.openysm.showcase.client.animation.molang.TLMBinding;
import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.client.model.ModelResourceBundle;
import org.openysm.showcase.client.model.PlayerModelBundle;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.geo.GeoReplacedEntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;

public final class TouhouLittleMaidCompatImpl {

    private TouhouLittleMaidCompatImpl() {
    }

    public static boolean isLoaded() {
        return false;
    }

    public static boolean isMaidEntity(Entity entity) {
        return false;
    }

    public static boolean isMaidRideable(Entity entity) {
        return false;
    }

    public static boolean isSimplePlanesEntity(Entity entity) {
        return false;
    }

    public static boolean isImmersiveAircraftEntity(Entity entity) {
        return false;
    }

    public static boolean isMaidItem(Item item) {
        return false;
    }

    public static String getMaidEntityId(Entity entity) {
        return "";
    }

    public static boolean isMaidSitting(LivingEntity livingEntity) {
        return false;
    }

    public static void registerMaidAnimStates(TLMBinding tlmBinding) {
        tlmBinding.livingEntityVar("is_begging", ctx -> ctx.geoInstance() instanceof ShowcaseMaidAnimatable maid && maid.maidBegging());
        tlmBinding.livingEntityVar("is_sitting", ctx -> ctx.geoInstance() instanceof ShowcaseMaidAnimatable maid && maid.maidSitting());
        tlmBinding.livingEntityVar("has_backpack", ctx -> ctx.geoInstance() instanceof ShowcaseMaidAnimatable maid && maid.maidHasBackpack());
        tlmBinding.livingEntityVar("favorability_point", ctx -> 0);
        tlmBinding.livingEntityVar("favorability_level", ctx -> 0);
        tlmBinding.livingEntityVar("task_id", ctx -> ctx.geoInstance() instanceof ShowcaseMaidAnimatable maid ? maid.maidTaskId() : StringPool.EMPTY);
        tlmBinding.livingEntityVar("schedule", ctx -> StringPool.EMPTY);
        tlmBinding.livingEntityVar("activity", ctx -> StringPool.EMPTY);
        tlmBinding.livingEntityVar("gomoku_win_count", ctx -> 0);
        tlmBinding.livingEntityVar("gomoku_rank", ctx -> 1);
        tlmBinding.livingEntityVar("game_statue", ctx -> StringPool.EMPTY);
        tlmBinding.livingEntityVar("backpack_type", ctx -> StringPool.EMPTY);
        tlmBinding.livingEntityVar("is_entity", ctx -> true);
        tlmBinding.livingEntityVar("is_statue", ctx -> false);
        tlmBinding.livingEntityVar("is_garage_kit", ctx -> false);
        tlmBinding.livingEntityVar("show_item", ctx -> StringPool.EMPTY);
    }

    public static PlayState handleMaidInteraction(AnimationEvent<LivingAnimatable<?>> event, LivingEntity livingEntity, Entity entity) {
        return null;
    }

    public static boolean isMaidChatAvailable() {
        return false;
    }

    public static void openMaidChat() {
    }

    public static Object buildControllers(PlayerModelBundle modelBundle, ModelResourceBundle resourceBundle) {
        return null;
    }

    public static GeoReplacedEntityRenderer<?, ?, ?> getMaidPreviewRenderer(LivingAnimatable<?> animatable) {
        return null;
    }
}
