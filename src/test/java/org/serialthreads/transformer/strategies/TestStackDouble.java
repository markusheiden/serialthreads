package org.serialthreads.transformer.strategies;

import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.context.IRunnable;

/**
 * Test object for capture and restore of operand stack values of type {@code double}.
 * The field reads put doubles onto the operand stack which are neither constants nor mirrored in locals,
 * so they have to be captured from the stack when the called method interrupts.
 */
public class TestStackDouble implements IRunnable {
    // Not final to avoid inlining.
    @SuppressWarnings("FieldCanBeFinal")
    private double base = 10.5;
    public double value = -1;
    public double valueDeep = -1;

    @Override
    @Interruptible
    public void run() {
        // One double on the operand stack across the interrupt: fast stack storage.
        value = base + interruptibleValue();
        // Nine doubles on the operand stack across the interrupt: exceeds the fast stack storage.
        valueDeep = base + (base + (base + (base + (base + (base + (base + (base + (base + interruptibleValue()))))))));
    }

    @Interruptible
    private double interruptibleValue() {
        interrupt();
        return 31.75;
    }

    @Interrupt
    private void interrupt() {
        // Method call will be redirected to interrupt code.
    }
}
