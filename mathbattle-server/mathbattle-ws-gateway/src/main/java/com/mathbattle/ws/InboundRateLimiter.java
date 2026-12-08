package com.mathbattle.ws;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Per-connection sliding 1-second inbound frame rate limiter.
 */
public final class InboundRateLimiter {
    private static final long WINDOW_MS = 1_000L;

    private final int maxFramesPerSec;
    private final Deque<Long> timestamps = new ArrayDeque<>();

    public InboundRateLimiter(int maxFramesPerSec) {
        if (maxFramesPerSec <= 0) {
            throw new IllegalArgumentException("maxFramesPerSec must be positive");
        }
        this.maxFramesPerSec = maxFramesPerSec;
    }

    public synchronized boolean tryAcquire(long nowMs) {
        while (!timestamps.isEmpty() && (nowMs - timestamps.peekFirst()) >= WINDOW_MS) {
            timestamps.pollFirst();
        }
        if (timestamps.size() >= maxFramesPerSec) {
            return false;
        }
        timestamps.addLast(nowMs);
        return true;
    }
}
