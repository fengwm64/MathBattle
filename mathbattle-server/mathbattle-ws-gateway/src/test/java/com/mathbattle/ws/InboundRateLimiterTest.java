package com.mathbattle.ws;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InboundRateLimiterTest {

    @Test
    void allowsFiveFramesPerSecondRejectsSixthAndReplenishesAfterOneSecond() {
        InboundRateLimiter limiter = new InboundRateLimiter(5);
        long t0 = 10_000L;

        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.tryAcquire(t0 + i * 100L), "Frame " + i + " should pass");
        }
        assertFalse(limiter.tryAcquire(t0 + 900L), "6th frame inside 1s window must fail");

        // At exact 1000ms after first frame (t0 + 1000), 1st frame expires -> replenished!
        assertTrue(limiter.tryAcquire(t0 + 1_000L), "Slot must replenish after 1s");
    }
}
