package org.openysm.showcase.client.entity;

import org.openysm.showcase.client.animation.AnimationTracker;
import org.jetbrains.annotations.NotNull;

public interface IPreviewAnimatable {
    @NotNull
    AnimationTracker getAnimationStateMachine();

    void setCustomAnimationActive(boolean active);
}