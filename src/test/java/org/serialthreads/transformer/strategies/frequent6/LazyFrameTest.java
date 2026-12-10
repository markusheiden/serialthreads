package org.serialthreads.transformer.strategies.frequent6;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.context.StackFrame;
import org.serialthreads.transformer.Strategies;
import org.serialthreads.transformer.classcache.ClassInfoCacheASM;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.serialthreads.transformer.ByteCodes.byteCode;
import static org.serialthreads.transformer.ByteCodes.readClass;

/**
 * Test that original methods get their frame at their start only, if they pass it to called methods.
 */
class LazyFrameTest {
    private static final String FRAME_NAME = Type.getInternalName(StackFrame.class);

    /**
     * A method, whose frame is used by interrupts only, gets its frame not until capturing it.
     */
    @Test
    void testInterrupts() throws Exception {
        var method = method("interrupts");
        assertThat(firstField(method)).isEqualTo("ready");
        assertThat(count(method, "nextFrame")).isEqualTo(2);
    }

    /**
     * Tail calls get the previous frame, so they do not need the frame of the method.
     */
    @Test
    void testInterruptAndTailCall() throws Exception {
        var method = method("interruptAndTailCall");
        assertThat(firstField(method)).isEqualTo("ready");
        assertThat(count(method, "nextFrame")).isEqualTo(1);
    }

    /**
     * A method, which calls other methods, gets its frame at its start to pass it on.
     */
    @Test
    void testCall() throws Exception {
        var method = method("call");
        assertThat(firstField(method)).isEqualTo("nextFrame");
        assertThat(count(method, "nextFrame")).isEqualTo(1);
    }

    /**
     * The transformed original method.
     */
    private MethodNode method(String name) throws IOException {
        var transformer = Strategies.FREQUENT6.getTransformer(new ClassInfoCacheASM(getClass().getClassLoader()));
        var transformed = readClass(transformer.transform(byteCode(Worker.class)));
        return transformed.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    /**
     * Name of the first field accessed or the first method of the frame called by the method.
     */
    private String firstField(MethodNode method) {
        for (var instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field) {
                return field.name;
            }
            if (instruction instanceof MethodInsnNode call && call.owner.equals(FRAME_NAME)) {
                return call.name;
            }
        }
        throw new AssertionError("No field access in " + method.name);
    }

    /**
     * Number of accesses to the field or of calls of the method of the frame in the method.
     */
    private int count(MethodNode method, String name) {
        var result = 0;
        for (var instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.name.equals(name) ||
                instruction instanceof MethodInsnNode call && call.owner.equals(FRAME_NAME) && call.name.equals(name)) {
                result++;
            }
        }
        return result;
    }

    //
    // Helper.
    //

    static class Worker {
        boolean ready;
        int value;

        @Interruptible
        void interrupts(int increment) {
            while (!ready) {
                interrupt();
            }
            value += increment;
            interrupt();
            value += increment;
        }

        @Interruptible
        int interruptAndTailCall(int increment) {
            while (!ready) {
                interrupt();
            }
            return tail(increment);
        }

        @Interruptible
        void call(int increment) {
            tail(increment);
            value += increment;
        }

        @Interruptible
        int tail(int increment) {
            interrupt();
            return value + increment;
        }

        @Interrupt
        void interrupt() {
            // Method call will be redirected to interrupt code.
        }
    }
}
