package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimation;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimationController;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimationControllerFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimationFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawBoneAnimation;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawControllerState;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawKeyframe;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawSoundEffect;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawTimelineEvent;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.openysm.showcase.resource.mxc.MxcModelData.Limit.*;
import static org.openysm.showcase.resource.mxc.MxcModelData.MAX_BONE_NAME_BYTES;
import static org.openysm.showcase.resource.mxc.MxcModelData.invalid;

final class MxcAnimationData {
    private static final float TICKS_PER_SECOND = 20f;
    private static final int MAX_PROGRAMS_PER_LIST = 65_536;

    private final MxcModelData budget;
    private final MxcPrograms programs;

    MxcAnimationData(MxcModelData budget, MxcPrograms programs) {
        this.budget = budget;
        this.programs = programs;
    }

    RawAnimationFile animationFile(MxcProto source, int type) throws IOException {
        RawAnimationFile file = new RawAnimationFile();
        file.animType = type;
        for (MxcProto entry : budget.read(source, 1, ANIMATION)) {
            RawAnimation animation = animation(entry);
            if (file.animations.putIfAbsent(animation.name, animation) != null) {
                throw invalid("duplicate animation " + animation.name);
            }
        }
        return file;
    }

    private RawAnimation animation(MxcProto source) throws IOException {
        RawAnimation animation = new RawAnimation();
        animation.name = source.text(1, "");
        float lengthTicks = source.number(2, 0f);
        // Official exports use Float.MAX_VALUE for a clip with no explicit duration or later keyframe.
        animation.length = lengthTicks == Float.MAX_VALUE ? Float.POSITIVE_INFINITY : lengthTicks / TICKS_PER_SECOND;
        animation.loopMode = switch (source.integer(3, 0)) {
            case 0, 2 -> 2;
            case 1 -> 1;
            case 3 -> 3;
            default -> throw invalid("unknown animation loop mode");
        };
        MxcProto weight = source.message(4);
        if (weight != null) animation.blendWeight = expression(weight);

        // Keep optional tracks for clips reused by other models. Playback binds the tracks to the active geometry.
        Set<String> tracks = new HashSet<>();
        for (MxcProto entry : budget.read(source, 5, TRACK)) {
            RawBoneAnimation track = new RawBoneAnimation();
            track.boneName = entry.text(1, "", MAX_BONE_NAME_BYTES);
            if (!tracks.add(track.boneName)) throw invalid("duplicate animated bone " + track.boneName);
            channel(entry, 2, track.rotation);
            channel(entry, 3, track.position);
            channel(entry, 4, track.scale);
            animation.boneAnimations.add(track);
        }

        for (MxcProto entry : budget.read(source, 6, EVENT)) {
            RawTimelineEvent event = new RawTimelineEvent();
            event.timestamp = seconds(entry, 2);
            event.events = programList(entry, 1);
            if (!event.events.isEmpty()) animation.timelineEvents.add(event);
        }
        animation.timelineEvents.sort(Comparator.comparingDouble(event -> event.timestamp));

        for (MxcProto entry : budget.read(source, 7, EVENT)) {
            RawSoundEffect effect = new RawSoundEffect();
            effect.effectName = entry.text(1, "");
            effect.timestamp = seconds(entry, 2);
            animation.soundEffects.add(effect);
        }
        return animation;
    }

    private void channel(MxcProto source, int field, List<RawKeyframe> frames) throws IOException {
        for (MxcProto entry : budget.read(source, field, KEYFRAME)) {
            RawKeyframe frame = new RawKeyframe();
            frame.timestamp = seconds(entry, 1);
            frame.interpolationMode = switch (entry.integer(2, 0)) {
                case 0, 1 -> 0;
                case 2 -> 2;
                default -> throw invalid("unknown animation easing mode");
            };
            List<MxcProto> pre = entry.messages(3, 3);
            List<MxcProto> post = entry.messages(4, 3);
            frame.preData = vector(pre);
            frame.hasPreData = !post.isEmpty();
            frame.postData = frame.hasPreData ? vector(post) : frame.preData.clone();
            frames.add(frame);
        }
        frames.sort(Comparator.comparingDouble(frame -> frame.timestamp));
    }

    private Object[] vector(List<MxcProto> values) throws IOException {
        if (values.size() == 1) {
            Object scalar = expression(values.getFirst());
            return new Object[]{scalar, scalar, scalar};
        }
        if (values.size() != 3) throw invalid("animation keyframe requires one or three components");
        return new Object[]{expression(values.get(0)), expression(values.get(1)), expression(values.get(2))};
    }

    private Object expression(MxcProto value) throws IOException {
        MxcProto program = value.message(2);
        if (program == null) return value.number(1, 0f);
        if (value.has(1)) throw invalid("animation expression contains a number and a program");
        return programs.decode(program);
    }

    RawAnimationControllerFile controllerFile(MxcProto source, String name) throws IOException {
        RawAnimationControllerFile file = new RawAnimationControllerFile();
        file.name = name;
        for (MxcProto entry : budget.read(source, 1, CONTROLLER)) {
            RawAnimationController controller = controller(entry);
            if (file.controllers.putIfAbsent(controller.animationName, controller) != null) {
                throw invalid("duplicate animation controller " + controller.animationName);
            }
        }
        return file;
    }

    private RawAnimationController controller(MxcProto source) throws IOException {
        RawAnimationController controller = new RawAnimationController();
        controller.animationName = source.text(1, "");
        controller.initialState = source.text(2, "");
        Set<String> states = new HashSet<>();
        for (MxcProto entry : budget.read(source, 3, STATE)) {
            RawControllerState state = state(entry);
            if (!states.add(state.name)) throw invalid("duplicate controller state " + state.name);
            controller.states.add(state);
        }
        if (source.has(2) && !states.contains(controller.initialState)) {
            throw invalid("unknown initial controller state " + controller.initialState);
        }
        if (controller.initialState.isEmpty() && (states.contains("") || states.contains("default"))) {
            throw invalid("controller initial state cannot be represented by the current runtime");
        }
        for (RawControllerState state : controller.states) {
            for (Map.Entry<String, String> transition : state.transitions) {
                if (!states.contains(transition.getKey())) {
                    throw invalid("unknown controller transition target " + transition.getKey());
                }
            }
        }
        return controller;
    }

    private RawControllerState state(MxcProto source) throws IOException {
        RawControllerState state = new RawControllerState();
        state.name = source.text(1, "");
        state.animations = controllerEdges(source, 2);
        state.transitions = controllerEdges(source, 3);
        state.onEntry = programList(source, 4);
        state.onExit = programList(source, 5);
        state.soundEffects = source.strings(8, budget.remaining(EVENT));
        budget.spend(EVENT, state.soundEffects.size());
        MxcProto blend = source.message(6);
        if (blend != null) blend(blend, state);
        return state;
    }

    private List<Map.Entry<String, String>> controllerEdges(MxcProto source, int field) throws IOException {
        List<MxcProto> entries = budget.read(source, field, EDGE);
        List<Map.Entry<String, String>> edges = new ArrayList<>(entries.size());
        for (MxcProto entry : entries) {
            edges.add(Map.entry(entry.text(1, ""), programs.decode(entry.requiredMessage(2))));
        }
        return edges;
    }

    private List<String> programList(MxcProto source, int field) throws IOException {
        List<MxcProto> entries = source.messages(field, MAX_PROGRAMS_PER_LIST);
        List<String> output = new ArrayList<>(entries.size());
        for (MxcProto entry : entries) output.add(programs.instruction(entry));
        return output;
    }

    private void blend(MxcProto source, RawControllerState state) throws IOException {
        // Both the upstream transition and our DTO consume blend duration and curve keys in seconds.
        state.blendTransitionValue = source.number(1, 0f);
        Map<Float, Float> points = new TreeMap<>();
        for (MxcProto entry : budget.read(source, 2, BLEND_POINT)) {
            float key = entry.number(1, 0f);
            float value = entry.number(2, 0f);
            if (points.putIfAbsent(key, value) != null) throw invalid("duplicate controller blend point");
        }
        if (!source.has(1) && points.size() >= 2) state.blendTransitions.putAll(points);
    }

    private static float seconds(MxcProto source, int field) throws IOException {
        return source.number(field, 0f) / TICKS_PER_SECOND;
    }
}
