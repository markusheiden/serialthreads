package org.serialthreads.transformer.strategies;

import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.context.IRunnable;

/**
 * Test object for tail call handling.
 */
public class TestTailCall implements IRunnable {
    public int value = -1;

    /**
     * Result of the tail calls of different instances sharing the same frames.
     */
    public int valueOwner = -1;

    private final Worker first = new Worker(10);
    private final Worker second = new Worker(200);

    @Override
    @Interruptible
    public void run() {
        value = method1();
        interrupt();
        valueOwner = first.forward(1) + second.forward(2);
    }

    @Interruptible
    private int method1() {
        return method2();
    }

    @Interruptible
    private int method2() {
        interrupt();
        return 1;
    }

    @Interrupt
    private void interrupt() {
        throw new UnsupportedOperationException("Method calls should be replaced by interrupt code");
    }

    /**
     * Worker whose instances share their frames, so each frame has to be restored for the correct instance.
     */
    private static final class Worker {
        private final int base;

        Worker(int base) {
            this.base = base;
        }

        /**
         * A method without a frame, whose tail call is a self call.
         */
        @Interruptible
        int forward(int value) {
            return compute(value);
        }

        @Interruptible
        private int compute(int value) {
            interrupt();
            return base + value;
        }

        @Interrupt
        private void interrupt() {
            throw new UnsupportedOperationException("Method calls should be replaced by interrupt code");
        }
    }
}
