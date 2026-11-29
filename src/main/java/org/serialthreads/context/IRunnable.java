package org.serialthreads.context;

import org.serialthreads.Interruptible;

/**
 * Runnable interface for serial threads.
 */
public interface IRunnable {
    /**
     * Run serial thread.
     *
     * @throws ThreadFinishedException
     *         If thread terminates.
     */
    @Interruptible
    void run() throws ThreadFinishedException;
}
