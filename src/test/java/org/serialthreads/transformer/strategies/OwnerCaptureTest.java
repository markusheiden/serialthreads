package org.serialthreads.transformer.strategies;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.tree.FieldInsnNode;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.transformer.IStrategy;
import org.serialthreads.transformer.Strategies;
import org.serialthreads.transformer.classcache.ClassInfoCacheASM;

import java.io.IOException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.objectweb.asm.Opcodes.PUTFIELD;
import static org.serialthreads.transformer.ByteCodes.byteCode;
import static org.serialthreads.transformer.ByteCodes.readClass;

/**
 * Test that the strategies capturing the owner just do so, if the method may be restored.
 */
class OwnerCaptureTest {
    static Stream<IStrategy> strategies() {
        return Stream.of(Strategies.FREQUENT3, Strategies.FREQUENT4, Strategies.FREQUENT5, Strategies.FREQUENT6);
    }

    /**
     * The strategies whose methods store their owner into the frame of their caller at their start.
     * FREQUENT5 and FREQUENT6 store the owner into the frame of the method itself when capturing, if it is still needed.
     */
    static Stream<IStrategy> strategiesStoringAtEntry() {
        return Stream.of(Strategies.FREQUENT3, Strategies.FREQUENT4);
    }

    /**
     * A method without interruptible method calls never captures, so its caller never needs its owner.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testLeaf(IStrategy strategy) throws Exception {
        assertThat(storesOwner(strategy, "leaf")).isFalse();
    }

    /**
     * A method with interruptible method calls has to pass its owner to its caller.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testInterrupting(IStrategy strategy) throws Exception {
        assertThat(storesOwner(strategy, "interrupting")).isTrue();
    }

    /**
     * A method without a frame, whose tail call is a self call, leaves storing the owner to the called method:
     * It gets the same previous frame and has the same owner.
     */
    @ParameterizedTest
    @MethodSource("strategies")
    void testForwardingSelf(IStrategy strategy) throws Exception {
        assertThat(storesOwner(strategy, "forwardingSelf")).isFalse();
    }

    /**
     * A method without a frame, whose tail call is a static call, has to store the owner on its own.
     */
    @ParameterizedTest
    @MethodSource("strategiesStoringAtEntry")
    void testForwardingStatic(IStrategy strategy) throws Exception {
        assertThat(storesOwner(strategy, "forwardingStatic")).isTrue();
    }

    /**
     * A method, whose tail call is a call of another instance, has to store the owner on its own.
     */
    @ParameterizedTest
    @MethodSource("strategiesStoringAtEntry")
    void testForwardingOther(IStrategy strategy) throws Exception {
        assertThat(storesOwner(strategy, "forwardingOther")).isTrue();
    }

    /**
     * Does the transformed original method store the owner?
     */
    boolean storesOwner(IStrategy strategy, String methodName) throws IOException {
        var transformer = strategy.getTransformer(new ClassInfoCacheASM(getClass().getClassLoader()));
        var clazz = readClass(transformer.transform(byteCode(Worker.class)));

        var method = clazz.methods.stream().filter(m -> m.name.equals(methodName)).findFirst().orElseThrow();
        for (var instruction : method.instructions) {
            if (instruction.getOpcode() == PUTFIELD && ((FieldInsnNode) instruction).name.equals("owner")) {
                return true;
            }
        }
        return false;
    }

    //
    // Helper.
    //

    static class Worker {
        int value;

        @Interruptible
        void leaf() {
            value++;
        }

        @Interruptible
        void interrupting() {
            leaf();
            interrupt();
        }

        @Interruptible
        void forwardingSelf() {
            interrupting();
        }

        @Interruptible
        void forwardingStatic() {
            staticInterrupting(this);
        }

        @Interruptible
        void forwardingOther(Worker other) {
            other.interrupting();
        }

        @Interruptible
        static void staticInterrupting(Worker worker) {
            worker.interrupting();
            worker.interrupt();
        }

        @Interrupt
        void interrupt() {
            // Method call will be redirected to interrupt code.
        }
    }
}
