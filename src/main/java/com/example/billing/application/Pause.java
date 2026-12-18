package com.example.billing.application;

import java.time.Duration;

/**
 * Waits between gateway calls; independent of the service {@code Clock}.
 */
public interface Pause {

    void sleep(Duration duration) throws InterruptedException;
}
