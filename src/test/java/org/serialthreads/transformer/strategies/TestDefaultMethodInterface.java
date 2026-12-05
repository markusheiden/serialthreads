package org.serialthreads.transformer.strategies;

import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;

/**
 * Interface of {@link TestDefaultMethod} with interruptible default methods.
 */
public interface TestDefaultMethodInterface {
    @Interruptible
    default int defaulted(int value) {
        var result = value + nested(0);
        pause();
        return result * 2;
    }

    @Interruptible
    default int nested(int value) {
        pause();
        return value + 1;
    }

    @Interrupt
    void pause();
}
