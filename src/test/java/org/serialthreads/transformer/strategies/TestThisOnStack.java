package org.serialthreads.transformer.strategies;

import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.context.IRunnable;

/**
 * Test object for values on the stack which stem from "this":
 * "this" itself and values loaded from "this" via final fields.
 * These values are not saved when capturing a frame, but loaded again from "this" when restoring it.
 */
public class TestThisOnStack implements IRunnable {
    /**
     * Number of interrupts until the run method finishes.
     */
    public static final int INTERRUPTS = 13;

    private final Helper first = new Helper(10);
    private final Helper second = new Helper(200);
    private final Inner innerA = new Inner(1000);
    private final Inner innerB = new Inner(2000);
    private final State state = new State();

    public int valueThis = -1;
    public int valueField = -1;
    public int valueAlias = -1;
    public int valueInner = -1;
    public int valueChain = -1;
    public boolean finished;

    @Override
    @Interruptible
    public void run() {
        valueThis = thisOnStack(1);
        valueField = fieldOnStack(2);
        valueAlias = alias(3);
        valueInner = innerA.compute(1) + innerB.plain(2);
        innerA.chain(4);
        valueChain = state.value;
        finished = true;
    }

    /**
     * "this" is on the stack while being interrupted.
     */
    @Interruptible
    private int thisOnStack(int value) {
        return add(value(value), value(value + 1));
    }

    /**
     * Final fields of "this" are on the stack while being interrupted.
     */
    @Interruptible
    private int fieldOnStack(int value) {
        return first.sum(value(value), second.sum(value(value + 1), value(value + 2)));
    }

    /**
     * A copy of "this" is on the stack while being interrupted, but "this" itself is not used anymore.
     */
    @Interruptible
    private int alias(int value) {
        var self = this;
        var a = staticValue(value);
        return self.add(a, staticValue(value + 1));
    }

    @Interruptible
    private int value(int value) {
        var result = value * 2;
        interrupt();
        return result + 1;
    }

    @Interruptible
    private static int staticValue(int value) {
        var result = value * 2;
        staticInterrupt();
        return result + 1;
    }

    private int add(int a, int b) {
        return a + b;
    }

    @Interrupt
    protected void interrupt() {
        throw new UnsupportedOperationException("Method calls should be replaced by interrupt code");
    }

    @Interrupt
    // The calls are replaced by the transformer.
    @SuppressWarnings("DoNotCallSuggester")
    protected static void staticInterrupt() {
        throw new UnsupportedOperationException("Method calls should be replaced by interrupt code");
    }

    /**
     * Not interruptible helper.
     */
    private static final class Helper {
        private final int base;

        Helper(int base) {
            this.base = base;
        }

        int sum(int a, int b) {
            return base + a + b;
        }
    }

    /**
     * State which is modified via a chain of final fields.
     */
    private static final class State {
        int value = -1;
    }

    /**
     * Inner class, which holds its outer instance in a final field.
     * Its instances share their frames, so each frame has to be restored for the correct instance.
     */
    private final class Inner {
        private final int base;

        Inner(int base) {
            this.base = base;
        }

        /**
         * The outer instance is on the stack while being interrupted, "this" is used afterwards.
         */
        @Interruptible
        int compute(int value) {
            return add(value(value), value(value + 1)) + base;
        }

        /**
         * The outer instance is on the stack while being interrupted, "this" is not used afterwards.
         */
        @Interruptible
        int plain(int value) {
            return add(value(value), value(value + 1));
        }

        /**
         * A final field of the outer instance is on the stack while being interrupted.
         */
        @Interruptible
        void chain(int value) {
            state.value = value(value) + value(value + 1);
        }
    }
}
