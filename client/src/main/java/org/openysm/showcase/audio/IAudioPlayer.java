package org.openysm.showcase.audio;

public interface IAudioPlayer {
    void release();

    boolean isStopped();
}