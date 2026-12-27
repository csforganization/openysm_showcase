package org.openysm.showcase.publication.test;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.client.animation.molang.YSMBinding;
import org.openysm.showcase.geckolib3.core.molang.builtin.QueryBinding;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.core.molang.variable.entity.EntityVariable;
import org.openysm.showcase.geckolib3.core.molang.variable.entity.LivingEntityVariable;
import org.openysm.showcase.network.message.S2CSyncPlayerStatePacket;

import java.util.Locale;
import java.util.UUID;

/** Replay the interval after tracking starts, before any movement packet supplies onGround. */
final class RemotePoseProbe {
    private final StringBuilder report = new StringBuilder();
    private final TestPlayer player;
    private final PlayerCapability cap;
    private boolean passed = true;

    static void run(Minecraft client) {
        if (!client.level.getBlockState(new BlockPos(0, 80, 0)).is(Blocks.STONE)
                || !client.level.getBlockState(new BlockPos(1, 80, 0)).is(Blocks.STONE_SLAB)
                || ClientModelManager.getModelContext("default").isEmpty()) return;
        var probe = new RemotePoseProbe(client);
        try {
            probe.exercise();
            probe.report.append(probe.passed ? "REMOTE POSE PASS\n" : "REMOTE POSE FAIL\n");
        } catch (Exception failure) {
            probe.report.append(failure).append('\n');
            failure.printStackTrace();
        } finally {
            probe.cap.clearModel();
            probe.player.discard();
            Signals.write("remote-pose-report", probe.report.toString());
        }
    }

    private static final class TestPlayer extends RemotePlayer {
        TestPlayer(Minecraft client, GameProfile profile) {
            super(client.level, profile);
        }

        void inWater(boolean value) {
            wasTouchingWater = value;
        }
    }

    private RemotePoseProbe(Minecraft client) {
        var profile = new GameProfile(UUID.randomUUID(), "PoseProbe");
        player = new TestPlayer(client, profile);
        player.recreateFromPacket(new ClientboundAddEntityPacket(1_000_001, profile.id(), 0.5, 81, 0.5,
                0, 0, EntityTypes.PLAYER, 0, Vec3.ZERO, 0));
        cap = new PlayerCapability(player);
        cap.initModelWithTexture("default", "default");
    }

    private void exercise() throws Exception {
        if (player.onGround()) throw new IllegalStateException("Spawn unexpectedly supplied onGround");
        check("spawn", "idle", true);
        player.setDeltaMovement(0.2, 0.42, 0);
        check("stale-velocity", "idle", true);
        player.setPose(Pose.CROUCHING);
        check("crouch", "sneaking", true);
        player.walkAnimation.update(0.6f, 1, 1);
        check("crouch-walk", "sneak", true);
        player.walkAnimation.stop();
        player.setPose(Pose.STANDING);
        BlockPos floor = new BlockPos(0, 80, 0);
        var stone = player.level().getBlockState(floor);
        try {
            player.level().setBlockAndUpdate(floor, Blocks.AIR.defaultBlockState());
            check("support-removed", "jump", false);
        } finally {
            player.level().setBlockAndUpdate(floor, stone);
        }
        check("support-restored", "idle", true);
        cap.clearModel();
        cap.initModelWithTexture("default", "default");
        check("rebind", "idle", true);
        player.setPos(0.5, 81 + 0.5 / 4096, 0.5);
        check("rounding", "idle", true);
        player.setPos(0.5, 81.01, 0.5);
        check("above-ground", "jump", false);
        player.setPos(1.5, 80.5, 0.5);
        check("slab", "idle", true);
        player.setPos(1.5, 81, 0.5);
        check("above-slab", "jump", false);
        player.setPos(0.5, 81, 0.5);
        check("land", "idle", true);
        player.getInterpolation().interpolateTo(player.position().add(0, 0.42, 0), 0, 0);
        check("takeoff", "jump", false);
        player.getInterpolation().cancel();
        player.setPos(0.5, 82, 0.5);
        check("air", "jump", false);
        cap.getPositionTracker().applySyncMessage(new S2CSyncPlayerStatePacket(player.getId()).setFlying(true));
        check("flying", "fly", false);
        player.setPos(0.5, 81, 0.5);
        check("fly-at-floor", "fly", false);
        cap.getPositionTracker().applySyncMessage(new S2CSyncPlayerStatePacket(player.getId()).setFlying(false));
        player.inWater(true);
        check("water", "swim_stand", false);
        player.inWater(false);
        player.walkAnimation.update(0.6f, 1, 1);
        check("walk-no-packet", "walk", true);
        player.setSprinting(true);
        check("run-no-packet", "run", true);
        player.walkAnimation.stop();
        check("stop-no-packet", "idle", true);
        player.setSprinting(false);
        player.setOnGround(true);
        player.walkAnimation.update(0.6f, 1, 1);
        check("walking", "walk", true);
        player.setSprinting(true);
        check("running", "run", true);
        player.walkAnimation.stop();
        check("sprint-stop", "idle", true);
        player.setSprinting(false);
        check("ground-packet", "idle", true);
    }

    private void check(String label, String expected, boolean ground) throws Exception {
        boolean raw = player.onGround();
        player.setOldPosAndRot();
        boolean moving = expected.equals("walk") || expected.equals("sneak") || expected.equals("run");
        if (moving) player.xo -= 0.125;
        // Allow the real controller to blend between poses, even at a 10 Hz refresh limit.
        for (int i = 0; i < 6; i++) {
            player.tickCount += 2;
            cap.tickModel();
            cap.submitAsyncUpdate(0.5f);
            var event = cap.awaitAsyncResult();
            if (event == null) throw new IllegalStateException("Missing worker result for " + label);
            if (i != 5) continue;
            var main = cap.getAnimationData().getAnimationControllerByName("player.main").selectedClip();
            var entity = new AnimationContext<Entity>(player, cap, event, event.getModelData());
            var living = new AnimationContext<LivingEntity>(player, cap, event, event.getModelData());
            Object onGround = ((EntityVariable) QueryBinding.INSTANCE.getProperty("is_on_ground")).evaluate(entity);
            Object sprint = ((EntityVariable) QueryBinding.INSTANCE.getProperty("is_sprinting")).evaluate(entity);
            float speed = ((Number) ((EntityVariable) QueryBinding.INSTANCE.getProperty("ground_speed")).evaluate(entity)).floatValue();
            Object jumping = ((LivingEntityVariable) QueryBinding.INSTANCE.getProperty("is_jumping")).evaluate(living);
            Object sneak = ((EntityVariable) QueryBinding.INSTANCE.getProperty("is_sneaking")).evaluate(entity);
            Object ysmSneak = ((EntityVariable) YSMBinding.INSTANCE.get().getProperty("is_sneak")).evaluate(entity);
            Object ctrl = ((LivingEntityVariable) CtrlBinding.INSTANCE.get().getProperty(expected)).evaluate(living);
            var leg = cap.getBone(StringPool.getName("RightLeg"));
            double angle = Math.toDegrees(leg.getRotationX() - leg.getInitialRotation().x);
            boolean ok = main != null && expected.equals(main.animationName) && Boolean.TRUE.equals(ctrl)
                    && raw == player.onGround() && Boolean.valueOf(ground).equals(onGround)
                    && Boolean.valueOf(expected.equals("jump")).equals(jumping)
                    && Boolean.valueOf(expected.equals("run")).equals(sprint)
                    && (!ground || speed == (moving ? 2.5f : 0f))
                    && Boolean.valueOf(player.getPose() == Pose.CROUCHING && ground).equals(sneak) && sneak.equals(ysmSneak)
                    && Double.isFinite(angle) && (!expected.equals("idle") || Math.abs(angle) < 0.01)
                    && (!expected.equals("jump") || Math.abs(angle) > 50);
            passed &= ok;
            report.append(String.format(Locale.ROOT,
                    "%s raw=%s ground=%s jump=%s sprint=%s speed=%.2f main=%s ctrl.%s=%s rightLeg=%.2f %s%n",
                    label, raw, onGround, jumping, sprint, speed, main == null ? null : main.animationName,
                    expected, ctrl, angle, ok ? "PASS" : "FAIL"));
        }
    }
}
