package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import net.minecraft.world.entity.TamableAnimal;
import org.openysm.showcase.client.animation.IAnimationPredicate;
import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.geckolib3.core.controller.CompositeAnimationController;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.model.provider.data.EntityModelData;
import org.openysm.showcase.publication.client.ShowcaseMaidClient.RenderLook;

/** A render-thread animatable for one real maid. Each draw samples the same entity as Tsumugi. */
public final class ShowcaseMaidAnimatable extends LivingAnimatable<TamableAnimal> {
    private RenderLook look;
    private boolean sitting;
    private boolean begging;
    private float headPitch;
    private float headYaw;

    ShowcaseMaidAnimatable(TamableAnimal maid) {
        super(maid, false);
    }

    boolean prepare(RenderLook next) {
        if (look == null || look.assembly() != next.assembly() || !look.model().equals(next.model())) {
            resetModel();
            look = next;
            initTransientWithTexture(next.model(), next.assembly(), next.texture());
        } else {
            if (!look.texture().equals(next.texture())) {
                look = next;
                setCurrentTexture(next.texture());
            }
            refreshModel();
        }
        return isModelReady() && getModelAssembly() == next.assembly()
                && next.texture().equals(getCurrentTextureName()) && getCurrentModel() != null;
    }

    void updatePose(boolean sitting, boolean begging, float pitch, float yaw) {
        this.sitting = sitting;
        this.begging = begging;
        this.headPitch = pitch;
        this.headYaw = yaw;
    }

    @Override
    public void applyHeadTracking(AnimationEvent<? extends org.openysm.showcase.geckolib3.core.AnimatableEntity<TamableAnimal>> event, boolean evaluated) {
        EntityModelData data = event.getModelData();
        data.rawHeadPitch = headPitch;
        data.headPitch = -headPitch;
        data.rawNetHeadYaw = headYaw;
        data.netHeadYaw = -headYaw;
        super.applyHeadTracking(event, evaluated);
    }

    @Override
    public TexturedModelWrapper buildRenderShape(ModelAssembly assembly, boolean isDefault) {
        return new TexturedModelWrapper(assembly, isDefault, false, true, 600);
    }

    @Override
    public void registerAnimationControllers() {
        addController("pre_main", (event, evaluator) -> PlayState.STOP);
        addController("main", (event, evaluator) -> movement(event));
        addController("post_main", (event, evaluator) -> PlayState.STOP);
        addController("hold_offhand", (event, evaluator) -> PlayState.STOP);
        addController("hold_mainhand", (event, evaluator) -> PlayState.STOP);
        addController("swing", (event, evaluator) -> {
            if (!entity.swinging) return PlayState.STOP;
            String name = entity.swingingArm == net.minecraft.world.InteractionHand.OFF_HAND ? "swing_offhand" : "swing_hand";
            return getAnimation(name) == null ? PlayState.STOP : IAnimationPredicate.predicate(event, name);
        });
        addController("use", (event, evaluator) -> {
            if (!entity.isUsingItem()) return PlayState.STOP;
            String name = entity.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND ? "use_offhand" : "use_mainhand";
            return play(event, name);
        });
        addController("parallel", (event, evaluator) -> PlayState.STOP);
    }

    private void addController(String slot, IAnimationPredicate<ShowcaseMaidAnimatable> predicate) {
        String maidKey = "maid." + slot;
        String key = getAnimationEntries(maidKey) != null ? maidKey : "player." + slot;
        addAnimationController(new CompositeAnimationController<>(this, key, 0.1f, predicate));
    }

    private PlayState movement(AnimationEvent<ShowcaseMaidAnimatable> event) {
        if (entity.isDeadOrDying()) return play(event, "death", "idle");
        if (entity.isSleeping()) return play(event, "sleep", "sit", "idle");
        if (entity.isPassenger() && entity.getVehicle() instanceof net.minecraft.world.entity.player.Player) {
            return play(event, "carryon:princess", "sit", "idle");
        }
        if (sitting || entity.isInSittingPose() || entity.isPassenger()) return play(event, "sit", "idle");
        if (begging) return play(event, "beg", "idle");
        if (entity.isSwimming()) return play(event, "swim", "walk", "idle");
        if (entity.isFallFlying()) return play(event, "elytra_fly", "fly", "idle");
        if (event.getLimbSwingAmount() > 0.05f) {
            return entity.isSprinting() ? play(event, "run", "walk", "idle") : play(event, "walk", "idle");
        }
        return play(event, "idle");
    }

    private PlayState play(AnimationEvent<ShowcaseMaidAnimatable> event, String... names) {
        for (String name : names) {
            if (getAnimation(name) != null) return IAnimationPredicate.predicate(event, name);
        }
        return PlayState.STOP;
    }
}
