package org.serialthreads.performance;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;

import java.util.concurrent.locks.LockSupport;

/**
 * Test to analyze performance of threading with {@link LockSupport}.
 */
class LockSupportSerialTest extends AbstractPerformanceTest {
    @BeforeEach
    void setUp() {
        for (var i = 0; i < counters.length; i++) {
            counters[i] = new ConcurrentSerialCounter(i);
        }
    }

    @Override
    protected void doUnlockThreads() throws Exception {
        super.doUnlockThreads();
        LockSupport.unpark(threads[0]);
    }

    @Override
    protected void doStop() {
        for (var i = 0; i < 100; i++) {
            for (var thread : threads) {
                LockSupport.unpark(thread);
            }
        }
    }

    private class ConcurrentSerialCounter extends Counter {
        private @Nullable Thread next;

        ConcurrentSerialCounter(int number) {
            super(number);
        }

        @Override
        protected void waitForStart() throws InterruptedException {
            next = threads[(number + 1) % COUNT];
            synchronized (lock) {
                ready = true;
            }
            LockSupport.park();
        }

        @Override
        protected final void tick(long count) {
            LockSupport.unpark(next);
            LockSupport.park();
        }
    }
}
