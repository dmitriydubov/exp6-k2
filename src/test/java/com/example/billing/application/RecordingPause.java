package com.example.billing.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Pause double: records requested durations without waiting; can be interrupted on a given pause.
 */
public final class RecordingPause implements Pause {

    private final List<Duration> pauses = new ArrayList<>();
    private int interruptOnPause;

    @Override
    public void sleep(Duration duration) throws InterruptedException {
        pauses.add(duration);
        if (pauses.size() == interruptOnPause) {
            throw new InterruptedException("interrupted in test");
        }
    }

    public void interruptOnPause(int pauseNumber) {
        this.interruptOnPause = pauseNumber;
    }

    public List<Duration> pauses() {
        return List.copyOf(pauses);
    }
}
