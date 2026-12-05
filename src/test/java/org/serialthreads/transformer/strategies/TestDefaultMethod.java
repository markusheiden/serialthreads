package org.serialthreads.transformer.strategies;

import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.context.IRunnable;

/**
 * Test object for interruptible default methods of interfaces.
 */
public class TestDefaultMethod implements IRunnable, TestDefaultMethodInterface {
    public int value = -1;

    @Override
    @Interruptible
    public void run() {
        value = defaulted(5);
        pause();
    }

    @Override
    @Interrupt
    public void pause() {
        throw new UnsupportedOperationException("Method calls should be replaced by interrupt code");
    }
}
