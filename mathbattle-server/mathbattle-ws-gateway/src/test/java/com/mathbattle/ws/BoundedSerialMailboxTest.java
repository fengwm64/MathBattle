package com.mathbattle.ws;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class BoundedSerialMailboxTest {

    @Test
    void preservesStrictFifoSerialOrderWithoutConcurrencyOverlap() throws Exception {
        try (var exec = Executors.newVirtualThreadPerTaskExecutor()) {
            BoundedSerialMailbox mailbox = new BoundedSerialMailbox(32, exec);
            List<Integer> observed = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch done = new CountDownLatch(25);

            for (int i = 0; i < 25; i++) {
                final int idx = i;
                assertTrue(mailbox.offer(() -> {
                    observed.add(idx);
                    done.countDown();
                }));
            }

            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(25, observed.size());
            for (int i = 0; i < 25; i++) {
                assertEquals(i, observed.get(i));
            }
        }
    }

    @Test
    void rejectsBeyondCapacity32() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        try (var exec = Executors.newVirtualThreadPerTaskExecutor()) {
            BoundedSerialMailbox mailbox = new BoundedSerialMailbox(32, exec);

            // First task blocks drain thread while next 32 fill the bounded queue
            assertTrue(mailbox.offer(() -> {
                try {
                    gate.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
            }));

            int accepted = 0;
            for (int i = 0; i < 40; i++) {
                if (mailbox.offer(() -> {})) {
                    accepted++;
                } else {
                    break;
                }
            }
            assertTrue(accepted <= 32, "Bounded queue must stop accepting beyond capacity 32");
            assertFalse(mailbox.offer(() -> {}));
            gate.countDown();
        }
    }
}
