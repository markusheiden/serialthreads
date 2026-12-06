package org.serialthreads.transformer.strategies;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.serialthreads.context.StackFrame;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.transformer.IStrategy;
import org.serialthreads.transformer.Strategies;
import org.serialthreads.transformer.classcache.ClassInfoCacheASM;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.objectweb.asm.Opcodes.GETFIELD;
import static org.objectweb.asm.Opcodes.PUTFIELD;
import static org.serialthreads.transformer.ByteCodes.byteCode;
import static org.serialthreads.transformer.ByteCodes.readClass;

/**
 * Test that the strategies supporting methods without a frame just fetch a frame of their own, if they need it.
 */
class FrameUsageTest {
    private static final String FRAME_NAME = Type.getInternalName(StackFrame.class);

    static Stream<IStrategy> strategies() {
        return Stream.of(Strategies.FREQUENT3, Strategies.FREQUENT4);
    }

    /**
     * A method with a single interrupt, which captures nothing, needs no frame.
     * It has to store its owner, because there is no called method which could do that.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testInterruptCapturingNothing(IStrategy strategy) throws Exception {
        assertThat(accesses(strategy, "trailing", GETFIELD, "next")).isFalse();
        assertThat(accesses(strategy, "trailing", PUTFIELD, "owner")).isTrue();
    }

    /**
     * A method with a single interrupt, which captures a local, needs a frame.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testInterruptCapturingLocal(IStrategy strategy) throws Exception {
        assertThat(accesses(strategy, "capturingLocal", GETFIELD, "next")).isTrue();
    }

    /**
     * A method with more than one interrupt needs a frame to store which one has been executed.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testInterrupts(IStrategy strategy) throws Exception {
        assertThat(accesses(strategy, "interrupts", GETFIELD, "next")).isTrue();
    }

    /**
     * A method, whose frame is used by interrupts only, gets its frame not until capturing it.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testLazyFrame(IStrategy strategy) throws Exception {
        assertThat(fields(strategy, "lazy")).containsSubsequence("ready", "nextFrame");
        assertThat(fields(strategy, "lazy")).containsOnlyOnce("nextFrame");
        assertThat(fields(strategy, "lazyWithResult")).containsSubsequence("ready", "nextFrame");
    }

    /**
     * A method, which calls other methods, gets its frame at its start to pass it on.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testEagerFrame(IStrategy strategy) throws Exception {
        assertThat(fields(strategy, "eager")).containsSubsequence("nextFrame", "ready");
        assertThat(fields(strategy, "eager")).containsOnlyOnce("nextFrame");
    }

    /**
     * Names of the fields accessed and of the methods of the frame called by the transformed original method,
     * in the order of the byte code.
     */
    List<String> fields(IStrategy strategy, String methodName) throws IOException {
        var transformer = strategy.getTransformer(new ClassInfoCacheASM(getClass().getClassLoader()));
        var clazz = readClass(transformer.transform(byteCode(Worker.class)));

        var method = clazz.methods.stream().filter(m -> m.name.equals(methodName)).findFirst().orElseThrow();
        var result = new ArrayList<String>();
        for (var instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field) {
                result.add(field.name);
            } else if (instruction instanceof MethodInsnNode call && call.owner.equals(FRAME_NAME)) {
                result.add(call.name);
            }
        }
        return result;
    }

    /**
     * Does the transformed original method or its copy access the field of the frame?
     */
    boolean accesses(IStrategy strategy, String methodName, int opcode, String field) throws IOException {
        var transformer = strategy.getTransformer(new ClassInfoCacheASM(getClass().getClassLoader()));
        var clazz = readClass(transformer.transform(byteCode(Worker.class)));

        var methods = clazz.methods.stream().filter(m -> m.name.equals(methodName) || m.name.startsWith(methodName + "$$")).toList();
        // The original method and its copy.
        assertThat(methods).hasSize(2);
        for (var method : methods) {
            for (var instruction : method.instructions) {
                if (instruction.getOpcode() == opcode && ((FieldInsnNode) instruction).name.equals(field)) {
                    return true;
                }
            }
        }
        return false;
    }

    //
    // Helper.
    //

    static class Worker {
        boolean ready;
        int value;

        @Interruptible
        void trailing() {
            value++;
            interrupt();
            value++;
        }

        @Interruptible
        void capturingLocal(int increment) {
            interrupt();
            value += increment;
        }

        @Interruptible
        void interrupts() {
            interrupt();
            interrupt();
        }

        @Interruptible
        void lazy(int increment) {
            while (!ready) {
                interrupt();
            }
            value += increment;
        }

        @Interruptible
        int lazyWithResult(int increment) {
            while (!ready) {
                interrupt();
            }
            return value + increment;
        }

        @Interruptible
        void eager(int increment) {
            interrupts();
            if (ready) {
                value += increment;
            }
        }

        @Interrupt
        void interrupt() {
            // Method call will be redirected to interrupt code.
        }
    }
}
