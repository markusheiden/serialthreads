package org.serialthreads.transformer.strategies;

import org.serialthreads.Interruptible;
import org.serialthreads.context.IRunnable;

/**
 * Test object for interrupts deep in the call stack.
 * The methods are interrupted multiple times at different levels of the call stack,
 * so that already restored methods call other methods again and exit to methods which are still captured.
 */
public class TestDeepStack extends TestDeepStackBase implements IRunnable {
    /**
     * Number of interrupts until the run method finishes.
     */
    public static final int INTERRUPTS = 13;

    public int valueLevels = -1;
    public int valueSuper = -1;
    /**
     * Result of the tail calls, whose return values are stored into a local before the return.
     */
    public long valueStoredTail = -1;

    public int valueTail = -1;

    /**
     * Result of the uninterrupted tail calls returning a long.
     */
    public long valuePassedOnLong = -1;

    /**
     * Result of the uninterrupted tail calls returning an object.
     */
    public String valuePassedOnObject = "";

    public boolean finished;

    @Override
    @Interruptible
    public void run() {
        valuePassedOnLong = passOnLong(1);
        valuePassedOnObject = passOnObject("a");
        valueLevels = level1(10);
        valueSuper = base(1);
        valueStoredTail = storedTail(20) + storedTailLong(2);
        valueTail = tail(7);
        finished = true;
    }

    /**
     * Interrupted in a called method, in itself and in a called static method.
     */
    @Interruptible
    private int level1(int x) {
        var y = x * 2;
        var result = level2(y) + y;
        interrupt();
        return result + staticLevel(this, result);
    }

    /**
     * Interrupted alternately in itself and in a called method.
     */
    @Interruptible
    private int level2(int y) {
        var sum = 0;
        for (var i = 0; i < 3; i++) {
            interrupt();
            sum += leaf(i) * y;
        }
        return sum;
    }

    @Interruptible
    private static int staticLevel(TestDeepStack target, int value) {
        target.interrupt();
        return value + 1;
    }

    /**
     * Interrupted in the overridden method and in itself.
     */
    @Override
    @Interruptible
    protected int base(int value) {
        var result = super.base(value);
        interrupt();
        return result + 1000;
    }

    /**
     * A method with a normal call followed by a tail call.
     */
    @Interruptible
    private int tail(int value) {
        var result = leaf(value);
        return leaf(result);
    }

    @Interruptible
    private int leaf(int value) {
        interrupt();
        return value + 1;
    }

    /**
     * Tail call in a method with a frame of its own: The long return value has to be passed on to the caller.
     */
    @Interruptible
    private long passOnLong(int value) {
        var result = triple(value);
        return triple(result + 1);
    }

    /**
     * Interruptible method which is never interrupted.
     */
    @Interruptible
    private long triple(long value) {
        if (value < 0) {
            interrupt();
        }
        return value * 3;
    }

    /**
     * Tail call in a method with a frame of its own: The object return value has to be passed on to the caller.
     */
    @Interruptible
    private String passOnObject(String value) {
        var result = mark(value);
        return mark(result);
    }

    /**
     * Interruptible method which is never interrupted.
     */
    @Interruptible
    private String mark(String value) {
        if (value.isEmpty()) {
            interrupt();
        }
        return value + "!";
    }

    /**
     * Tail call, whose return value is stored into a local before the return. The called method is interrupted.
     */
    @Interruptible
    private int storedTail(int value) {
        var result = leaf(value);
        return result;
    }

    /**
     * Tail call, whose return value is stored into a local before the return. The called method is not interrupted.
     */
    @Interruptible
    private long storedTailLong(long value) {
        var result = triple(value);
        return result;
    }
}
