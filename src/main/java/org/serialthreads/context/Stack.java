package org.serialthreads.context;

import org.jspecify.annotations.Nullable;

import static java.util.Objects.requireNonNull;

/**
 * Stack for all frames of a thread.
 */
public final class Stack implements SerialThread {
    /**
     * Name.
     */
    private final String name;

    /**
     * The first frame.
     */
    public StackFrame first;

    /**
     * The currently active frame.
     * For transformers which resume frames lazily, this is the frame to resume at, see {@link #resume()}:
     * The innermost captured frame, or its previous frame, if its method has nothing left to do but to return.
     */
    public StackFrame frame;

    /**
     * Is the thread in the capturing or restoring phase?.
     */
    public boolean serializing;

    /**
     * Return value of the last executed method: Object.
     */
    public @Nullable Object returnObject;

    /**
     * Return value of the last executed method: int.
     */
    public int returnInt;

    /**
     * Return value of the last executed method: long.
     */
    public long returnLong;

    /**
     * Return value of the last executed method: float.
     */
    public float returnFloat;

    /**
     * Return value of the last executed method: double.
     */
    public double returnDouble;

    /**
     * Constructor.
     *
     * @param runnable
     *         Runnable.
     * @param frameSize
     *         Default size of frames.
     */
    public Stack(Object runnable, int frameSize) {
        this.name = runnable.getClass().getSimpleName();
        this.first = new StackFrame(this, null, frameSize);
        this.frame = first;

        serializing = false;
        returnObject = null;
        returnInt = 0;
        returnLong = 0;
        returnFloat = 0;
        returnDouble = 0;
    }

    @Override
    public String getName() {
        return name;
    }

    /**
     * Resume the execution at the innermost captured frame.
     * <p>
     * Instead of restoring the whole call stack, just the method of the innermost captured frame is continued.
     * The method of the previous frame is continued not until this method exits, and so on.
     * The first frame belongs to the run method, which continues itself, when this method returns false.
     * <p>
     * Do NOT use, except for transformers!
     *
     * @return Whether the thread has been interrupted again.
     */
    // TODO markus 2026-12-05: Does this really belong here?
    public boolean resume() {
        var first = this.first;
        var frame = this.frame;
        while (frame != first) {
            if (frame.continuation.resume(frame)) {
                // Interrupted again: All not yet continued frames are still captured.
                return true;
            }

            // The method exited normally -> continue its caller.
            frame = requireNonNull(frame.previous);
        }

        return false;
    }

    /**
     * Resets all frames below this.
     * Needed after an exception has been thrown to clean up the stack.
     *
     * @param resetTo
     *         Frame to reset to.
     */
    public void resetTo(StackFrame resetTo) {
        for (var frame = resetTo.next; frame != null; frame = frame.next) {
            frame.reset();
        }
    }

    /**
     * Resets the complete stack, so that the thread can be started again.
     */
    public void reset() {
        // Reset the first frame too, so that the run() method starts from the beginning again.
        first.reset();
        resetTo(first);
        frame = first;

        serializing = false;
        returnObject = null;
        returnInt = 0;
        returnLong = 0;
        returnFloat = 0;
        returnDouble = 0;
    }

    @Override
    public String toString() {
        return name;
    }
}
