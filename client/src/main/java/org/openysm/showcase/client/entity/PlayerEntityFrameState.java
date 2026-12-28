package org.openysm.showcase.client.entity;

import org.openysm.showcase.client.event.ClientTickEvent;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.network.message.S2CSyncPlayerStatePacket;
import it.unimi.dsi.fastutil.objects.Object2ByteOpenHashMap;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

public class PlayerEntityFrameState extends LivingEntityFrameState<Player> {

    public static final float MIN_STRIDE = 0.05f;
    // One unit of the relative movement packet's fixed-point position.
    private static final double FOOT_TOLERANCE = 1.0 / 4096.0;

    private final boolean isLocalPlayer;

    private final Object2ByteOpenHashMap<Holder<MobEffect>> effectAmplifiers;

    private boolean isFlying;

    private int supportTick = Integer.MIN_VALUE;
    private int supportClientTick;
    private boolean supported;

    private int experienceLevel;

    private int health;

    private int maxHealth;

    private int foodLevel;

    private float strafeInput;

    private float verticalInput;

    private float forwardInput;

    private boolean isShieldBlocking;

    private static float headYawDelta;

    private static float lastYRot;

    public PlayerEntityFrameState(Player player, boolean isLocalPlayer) {
        super(player);
        this.isLocalPlayer = isLocalPlayer;
        this.effectAmplifiers = new Object2ByteOpenHashMap<>(8);
    }

    // Rendering can reset the inherited interpolation state when a look is bound. The
    // synchronized player state belongs to this entity, which keeps receiving sparse deltas.
    public void applySyncMessage(S2CSyncPlayerStatePacket message) {
        if (message.isFullSync()) {
            this.effectAmplifiers.clear();
            this.isShieldBlocking = false;
        }
        if ((message.flags & 2) != 0) {
            this.isFlying = message.isFlying;
        }
        if ((message.flags & 4) != 0) {
            this.effectAmplifiers.putAll(message.effectAmplifiers);
        }
        if ((message.flags & 8) != 0) {
            this.experienceLevel = message.experienceLevel;
        }
        if ((message.flags & 16) != 0) {
            this.foodLevel = message.foodLevel;
        }
        if ((message.flags & 32) != 0) {
            this.health = message.health;
        }
        if ((message.flags & 64) != 0) {
            this.maxHealth = message.maxHealth;
        }
        if ((message.flags & 128) != 0) {
            this.strafeInput = message.strafeInput / 127.0f;
        }
        if ((message.flags & 256) != 0) {
            this.verticalInput = message.verticalInput / 127.0f;
        }
        if ((message.flags & 512) != 0) {
            this.forwardInput = message.forwardInput / 127.0f;
        }
        if ((message.flags & 1024) != 0) {
            this.isShieldBlocking = message.shieldBlockCooldown;
        }
    }

    public boolean isFlying() {
        if (this.isLocalPlayer) {
            return this.entity.getAbilities().flying;
        }
        return this.isFlying;
    }

    // A remote spawn has no onGround bit. Sample only on the client thread, before
    // scheduling the animation worker. Never write the inferred state back to Minecraft.
    public void sampleGroundSupport() {
        // A tracked player can stop ticking while the surrounding chunks change.
        int clientTick = ClientTickEvent.getTickCount();
        if (supportTick == entity.tickCount && supportClientTick == clientTick) return;
        supportTick = entity.tickCount;
        supportClientTick = clientTick;
        supported = false;
        if (entity.onGround() || isFlying() || entity.isPassenger() || entity.isFallFlying()
                || entity.isInWater() || entity.isInLava() || entity.isSwimming() || entity.isSpectator()) return;
        // Movement packets can start a jump before interpolation has moved the feet.
        // Velocity alone can be stale for a motionless remote player.
        if (entity.getY() != entity.yo || (entity.isInterpolating()
                && entity.getInterpolation().position().y != entity.getY())) return;
        AABB box = entity.getBoundingBox();
        AABB feet = new AABB(box.minX, box.minY - FOOT_TOLERANCE, box.minZ, box.maxX, box.minY, box.maxZ);
        supported = !entity.level().noBlockCollision(entity, feet);
    }

    private static boolean onGround(Entity entity, AnimatableEntity<?> model) {
        return entity.onGround() || entity instanceof RemotePlayer && model.getEntity() == entity
                && model.getPositionTracker() instanceof PlayerEntityFrameState state && state.supported;
    }

    public static boolean onGround(IContext<? extends Entity> context) {
        return onGround(context.entity(), context.geoInstance());
    }

    public static boolean onGround(AnimationEvent<?> event) {
        var model = event.getAnimatable();
        return onGround(model.getEntity(), model);
    }

    public static boolean sprinting(Entity entity, AnimationEvent<?> event) {
        if (!entity.isSprinting()) return false;
        var model = event.getAnimatable();
        // A delayed sprint flag cannot sustain a run after the observed stride has stopped.
        if (entity instanceof RemotePlayer && model.getEntity() == entity
                && model.getPositionTracker() instanceof PlayerEntityFrameState && onGround(entity, model)) {
            return Math.abs(event.getLimbSwingAmount()) > MIN_STRIDE;
        }
        return true;
    }

    public int getExperienceLevel() {
        return this.experienceLevel;
    }

    public int getHealth() {
        return this.health;
    }

    public int getMaxHealth() {
        return this.maxHealth;
    }

    public int getFoodLevel() {
        return this.foodLevel;
    }

    public float getStrafeInput() {
        return this.strafeInput;
    }

    public float getVerticalInput() {
        return this.verticalInput;
    }

    public float getForwardInput() {
        return this.forwardInput;
    }

    public boolean isShieldBlocking() {
        return this.isShieldBlocking;
    }

    public byte getEffectAmplifier(Holder<MobEffect> mobEffect) {
        if (this.isLocalPlayer) {
            MobEffectInstance effect = this.entity.getEffect(mobEffect);
            if (effect != null) {
                return (byte) (effect.getAmplifier() + 1);
            }
            return (byte) 0;
        }
        return this.effectAmplifiers.getOrDefault(mobEffect, (byte) 0);
    }

    @Override
    public void onTickUpdate(int currentTick, int previousTick) {
        if (this.isLocalPlayer) {
            updateHeadYaw(this.entity, currentTick, previousTick);
        }
        super.onTickUpdate(currentTick, previousTick);
    }

    private static void updateHeadYaw(Player player, int currentTick, int previousTick) {
        float yRot = player.getYRot();
        if (previousTick > 0) {
            headYawDelta = ((yRot - lastYRot) * 20.0f) / (currentTick - previousTick);
        }
        lastYRot = yRot;
    }

    public static float getHeadYawDelta() {
        return headYawDelta;
    }
}
