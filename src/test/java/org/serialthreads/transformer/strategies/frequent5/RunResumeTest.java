package org.serialthreads.transformer.strategies.frequent5;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.context.Continuation;
import org.serialthreads.context.IRunnable;
import org.serialthreads.transformer.Strategies;
import org.serialthreads.transformer.classcache.ClassInfoCacheASM;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.objectweb.asm.Opcodes.PUTFIELD;
import static org.serialthreads.transformer.ByteCodes.byteCode;
import static org.serialthreads.transformer.ByteCodes.readClass;

/**
 * Test that run methods just resume other frames and just set the frame to resume at, if there are other frames.
 */
class RunResumeTest {
    private static final String CONTINUATION_NAME = Type.getInternalName(Continuation.class);

    /**
     * A run method containing just interrupts has no other frames to resume:
     * The frame to resume at is always its own.
     */
    @Test
    void testInterrupts() throws Exception {
        var run = run(Interrupts.class);
        assertThat(resumes(run)).isFalse();
        assertThat(setsInnermostFrame(run)).isFalse();
    }

    /**
     * A run method calling interruptible methods has to resume their frames.
     */
    @Test
    void testCalls() throws Exception {
        var run = run(Calls.class);
        assertThat(resumes(run)).isTrue();
        assertThat(setsInnermostFrame(run)).isTrue();
    }

    /**
     * The transformed run method of the class.
     */
    private MethodNode run(Class<?> clazz) throws IOException {
        var transformer = Strategies.FREQUENT5.getTransformer(new ClassInfoCacheASM(getClass().getClassLoader()));
        var transformed = readClass(transformer.transform(byteCode(clazz)));
        return transformed.methods.stream().filter(method -> method.name.equals("run")).findFirst().orElseThrow();
    }

    /**
     * Does the method call "Continuation.resume(StackFrame)"?
     */
    private boolean resumes(MethodNode method) {
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode methodCall &&
                methodCall.owner.equals(CONTINUATION_NAME) && methodCall.name.equals("resume")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Does the method store "Stack.frame"?
     */
    private boolean setsInnermostFrame(MethodNode method) {
        for (var instruction : method.instructions) {
            if (instruction.getOpcode() == PUTFIELD && instruction instanceof FieldInsnNode field && field.name.equals("frame")) {
                return true;
            }
        }
        return false;
    }

    //
    // Helper.
    //

    static class Interrupts implements IRunnable {
        int value;

        @Override
        @Interruptible
        public void run() {
            for (var i = 0; i < 3; i++) {
                value += i;
                interrupt();
            }
            interrupt();
        }

        @Interrupt
        void interrupt() {
            // Method call will be redirected to interrupt code.
        }
    }

    static class Calls implements IRunnable {
        int value;

        @Override
        @Interruptible
        public void run() {
            call();
            value++;
            interrupt();
        }

        @Interruptible
        void call() {
            interrupt();
            value++;
        }

        @Interrupt
        void interrupt() {
            // Method call will be redirected to interrupt code.
        }
    }
}
