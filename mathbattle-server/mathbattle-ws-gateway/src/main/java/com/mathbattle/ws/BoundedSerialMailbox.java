package com.mathbattle.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded per-connection FIFO serial mailbox executing on JDK 21 virtual threads.
 * Guarantees strict command ordering per WS connection while providing backpressure at capacity.
 */
public final class BoundedSerialMailbox {
    private static final Logger log = LoggerFactory.getLogger(BoundedSerialMailbox.class);

    private final ArrayBlockingQueue<Runnable> queue;
    private final Executor executor;
    private final AtomicBoolean draining = new AtomicBoolean(false);
    private volatile boolean closed = false;

    public BoundedSerialMailbox(int capacity, Executor executor) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    public boolean offer(Runnable task) {
        Objects.requireNonNull(task, "task");
        if (closed || !queue.offer(task)) {
            return false;
        }
        scheduleDrain();
        return true;
    }

    public void close() {
        closed = true;
    }

    public int pendingCount() {
        return queue.size();
    }

    private void scheduleDrain() {
        if (draining.compareAndSet(false, true)) {
            executor.execute(this::drainLoop);
        }
    }

    private void drainLoop() {
        try {
            Runnable task;
            while ((task = queue.poll()) != null) {
                try {
                    task.run();
                } catch (Throwable t) {
                    log.error("Unhandled error inside WS serial mailbox", t);
                }
            }
        } finally {
            draining.set(false);
            if (!queue.isEmpty() && draining.compareAndSet(false, true)) {
                executor.execute(this::drainLoop);
            }
        }
    }
}
