package org.serialthreads.transformer.strategies;

import org.jspecify.annotations.Nullable;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.context.IRunnable;

/**
 * Test object for trailing interrupts:
 * Interrupts which are directly followed by the return of a local, a constant or nothing.
 * Lazily restoring transformers do not continue such methods, but their callers.
 */
public class TestTrailingInterrupt implements IRunnable {
    /**
     * Number of interrupts until the run method finishes.
     */
    public static final int INTERRUPTS = 11;

    public int valueLocal = -1;
    public int valueVoid = -1;
    public int valueNested = -1;
    public int valueTail = -1;
    public long valueLong = -1;
    public String valueObject = "";
    public int valueResumed = -1;
    public int valueStatic = -1;
    public boolean valueBoolean;
    public boolean finished;

    @Override
    @Interruptible
    public void run() {
        valueLocal = local(1);
        trailingVoid();
        valueNested = nested(10);
        valueTail = tail(3);
        valueLong = wide(5);
        valueObject = text("a");
        valueResumed = resumed(2);
        valueStatic = staticLocal(this, 8);
        valueBoolean = constantNull() == null;
        finished = true;
    }

    /**
     * Trailing interrupt returning a local. The caller is the run method.
     */
    @Interruptible
    private int local(int value) {
        var result = value + 1;
        interrupt();
        return result;
    }

    /**
     * Trailing interrupt returning nothing.
     */
    @Interruptible
    private void trailingVoid() {
        valueVoid = 1;
        interrupt();
    }

    /**
     * Trailing interrupt returning a constant.
     */
    @Interruptible
    private int constant() {
        interrupt();
        return 7;
    }

    /**
     * Trailing interrupt returning a null constant.
     */
    @Interruptible
    private @Nullable String constantNull() {
        interrupt();
        return null;
    }

    /**
     * The callers of the trailing interrupts are continued instead: Once in the original method, once in its copy.
     */
    @Interruptible
    private int nested(int value) {
        var x = local(value);
        var y = constant();
        return x + y;
    }

    /**
     * Tail call of a method with a trailing interrupt: The caller of this method is continued.
     */
    @Interruptible
    private int tail(int value) {
        return local(value);
    }

    /**
     * Trailing interrupt returning a long.
     */
    @Interruptible
    private long wide(long value) {
        var result = value * 3;
        interrupt();
        return result;
    }

    /**
     * Trailing interrupt returning an object.
     */
    @Interruptible
    private String text(String value) {
        var result = value + "!";
        interrupt();
        return result;
    }

    /**
     * Trailing interrupt in an already continued method.
     */
    @Interruptible
    private int resumed(int value) {
        interrupt();
        var result = value * 2;
        interrupt();
        return result;
    }

    /**
     * Trailing interrupt in a static method.
     */
    @Interruptible
    private static int staticLocal(TestTrailingInterrupt target, int value) {
        var result = value + 3;
        target.interrupt();
        return result;
    }

    @Interrupt
    protected void interrupt() {
        throw new UnsupportedOperationException("Method calls should be replaced by interrupt code");
    }
}
