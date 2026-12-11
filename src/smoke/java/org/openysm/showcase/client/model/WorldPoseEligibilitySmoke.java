package org.openysm.showcase.client.model;

import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.apache.commons.lang3.tuple.Pair;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.builder.AnimationController;
import org.openysm.showcase.geckolib3.core.builder.AnimationState;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
import org.openysm.showcase.geckolib3.core.event.ParticleEventKeyFrame;
import org.openysm.showcase.geckolib3.core.keyframe.BoneAnimation;
import org.openysm.showcase.geckolib3.core.keyframe.event.EventKeyFrame;
import org.openysm.showcase.geckolib3.core.molang.value.FloatValue;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoBone;
import org.openysm.showcase.resource.models.GeometryDescription;

public final class WorldPoseEligibilitySmoke {
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) {
        var locators = new String[35][];
        Arrays.setAll(locators, ignored -> new String[0]);
        var mesh = new GeoModel(new GeoBone[0], locators, new boolean[3],
                new GeometryDescription("geometry.lod_probe", 16, 16, 1, 1, new double[3]), new boolean[1]);
        var functions = new Object2ReferenceOpenHashMap<String, IValue>();
        var events = new Object2ReferenceOpenHashMap<String, List<IValue>>();
        var resources = new ModelResourceBundle(Map.of(), functions, events, Map.of());
        IValue opaque = evaluator -> { throw new AssertionError("should not evaluate at load time"); };
        var idle = animation(FloatValue.ONE, FloatValue.ONE);
        check(WorldPoseEligibility.canReduce(mesh, List.of(idle), List.of(), resources), "ordinary timeline permits reduction");
        check(!WorldPoseEligibility.canReduce(mesh, List.of(animation(FloatValue.ONE, opaque)), List.of(), resources),
                "timeline may depend on a pose even on a clip without bones");
        check(!WorldPoseEligibility.canReduce(mesh, List.of(animation(opaque, FloatValue.ONE)), List.of(), resources),
                "blend weight must not read a stale pose");
        var transition = new AnimationState("waiting", new Pair[0], new Pair[]{Pair.of("moving", opaque)},
                new String[0], new IValue[0], new IValue[0], null, false);
        var controller = new AnimationController("waiting", new AnimationState[]{transition});
        check(!WorldPoseEligibility.canReduce(mesh, List.of(idle), List.of(controller), resources), "transition is checked");
        functions.put("calledIndirectly", opaque);
        check(!WorldPoseEligibility.canReduce(mesh, List.of(idle), List.of(), resources), "authored helper is checked");
        functions.clear();
        events.put("player_update", List.of(opaque));
        check(!WorldPoseEligibility.canReduce(mesh, List.of(idle), List.of(), resources), "model events are checked");
        System.out.println("World pose eligibility passed: timeline, blend weight, controller, functions and events.");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Animation animation(IValue blendWeight, IValue instruction) {
        return new Animation("idle", 20, ILoopType.EDefaultLoopTypes.LOOP, null, null, blendWeight, null,
                new BoneAnimation[0], new EventKeyFrame[0], new ParticleEventKeyFrame[0],
                new EventKeyFrame[]{new EventKeyFrame<>(1, new IValue[]{instruction})});
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
