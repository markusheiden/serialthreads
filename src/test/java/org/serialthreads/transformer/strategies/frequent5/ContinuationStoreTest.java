package org.serialthreads.transformer.strategies.frequent5;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.FieldInsnNode;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.transformer.Strategies;
import org.serialthreads.transformer.classcache.ClassInfoCacheASM;

import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.objectweb.asm.Opcodes.GETFIELD;
import static org.objectweb.asm.Opcodes.IF_ACMPNE;
import static org.objectweb.asm.Opcodes.PUTFIELD;
import static org.serialthreads.transformer.ByteCodes.byteCode;
import static org.serialthreads.transformer.ByteCodes.readClass;

/**
 * Test that the continuation of a frame is just stored, if it has changed.
 * Stable call chains capture the same method again and again at the same depth,
 * for them the unconditional store is measurably slower.
 */
class ContinuationStoreTest {
    /**
     * The continuation is compared with the one of the frame before it is stored.
     */
    @Test
    void testConditionalStore() throws Exception {
        var transformer = Strategies.FREQUENT5.getTransformer(new ClassInfoCacheASM(getClass().getClassLoader()));
        var transformed = readClass(transformer.transform(byteCode(Worker.class)));
        var method = transformed.methods.stream().filter(m -> m.name.equals("call")).findFirst().orElseThrow();

        // The accesses of the continuation and the comparison, in the order of the byte code.
        var opcodes = new ArrayList<Integer>();
        for (var instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.name.equals("continuation") ||
                instruction.getOpcode() == IF_ACMPNE) {
                opcodes.add(instruction.getOpcode());
            }
        }
        assertThat(opcodes).containsExactly(GETFIELD, IF_ACMPNE, PUTFIELD);
    }

    //
    // Helper.
    //

    static class Worker {
        int value;

        @Interruptible
        void call(int increment) {
            leaf();
            value += increment;
        }

        @Interruptible
        void leaf() {
            interrupt();
            value++;
        }

        @Interrupt
        void interrupt() {
            // Method call will be redirected to interrupt code.
        }
    }
}
