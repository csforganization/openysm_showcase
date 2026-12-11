package org.openysm.showcase.geckolib3.core.keyframe;

import org.openysm.showcase.geckolib3.core.keyframe.bone.BoneKeyFrame;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;

import java.util.List;

public class BoneAnimation {

    public final String boneName;

    public final int boneId;

    public final List<BoneKeyFrame> rotationKeyFrames;

    public final List<BoneKeyFrame> positionKeyFrames;

    public final List<BoneKeyFrame> scaleKeyFrames;

    public BoneAnimation(String boneName, List<BoneKeyFrame> rotationKeyFrames, List<BoneKeyFrame> positionKeyFrames, List<BoneKeyFrame> scaleKeyFrames) {
        this.boneName = boneName;
        this.boneId = StringPool.computeIfAbsent(boneName);
        this.rotationKeyFrames = rotationKeyFrames;
        this.positionKeyFrames = positionKeyFrames;
        this.scaleKeyFrames = scaleKeyFrames;
    }

    /** An omitted clip duration is the latest positive transform key, if there is one. */
    public static float latestKeyframeTick(List<BoneAnimation> tracks) {
        float end = 0;
        for (var track : tracks) {
            end = Math.max(end, latestKeyframeTickInChannel(track.rotationKeyFrames));
            end = Math.max(end, latestKeyframeTickInChannel(track.positionKeyFrames));
            end = Math.max(end, latestKeyframeTickInChannel(track.scaleKeyFrames));
        }
        return end;
    }

    private static float latestKeyframeTickInChannel(List<BoneKeyFrame> frames) {
        for (int i = frames.size() - 1; i >= 0; i--) {
            // Processed frames describe segments; their end is the timestamp of the authored key.
            float tick = frames.get(i).getEndTick();
            if (Float.isFinite(tick)) return tick;
        }
        return 0;
    }
}