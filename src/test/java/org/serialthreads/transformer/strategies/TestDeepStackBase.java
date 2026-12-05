package org.serialthreads.transformer.strategies;

import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;

/**
 * Base class of {@link TestDeepStack} with an overridden interruptible method.
 */
public class TestDeepStackBase {
    @Interruptible
    protected int base(int value) {
        interrupt();
        return value + 100;
    }

    @Interrupt
    protected void interrupt() {
        throw new UnsupportedOperationException("Method calls should be replaced by interrupt code");
    }
}
