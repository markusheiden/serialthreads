package org.serialthreads.transformer.strategies.frequent6;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.transformer.Strategies;
import org.serialthreads.transformer.classcache.ClassInfoCacheASM;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.objectweb.asm.Opcodes.IF_ACMPEQ;
import static org.objectweb.asm.Opcodes.PUTFIELD;
import static org.serialthreads.transformer.ByteCodes.byteCode;
import static org.serialthreads.transformer.ByteCodes.readClass;

/**
 * Test that each restore point of a method has a copy and a continuation of its own,
 * which replace the restore code dispatcher.
 */
class CopyPerRestorePointTest {
    /**
     * A method has one copy per restore point, none of them dispatches via the frame.
     */
    @Test
    void testCopies() throws Exception {
        var transformed = transform();

        assertThat(copies(transformed, "loop")).extracting(method -> method.name)
                .containsExactlyInAnyOrder("loop$$_I_V$$0", "loop$$_I_V$$1");
        assertThat(copies(transformed, "line")).extracting(method -> method.name)
                .containsExactlyInAnyOrder("line$$__V$$0", "line$$__V$$1");

        for (var method : transformed.methods) {
            if (!method.name.equals("run")) {
                assertThat(usesMethodIndex(method)).as(method.name).isFalse();
            }
        }
    }

    /**
     * Original methods store the continuation of the captured restore point, if the frame holds another one.
     */
    @Test
    void testOriginal() throws Exception {
        var loop = method(transform(), "loop");

        assertThat(storedContinuations(loop)).containsExactly("loop$$_I_V$$0", "loop$$_I_V$$1");
        assertThat(comparisons(loop)).isEqualTo(2);
    }

    /**
     * A copy is called by the continuation of its restore point, so its frame holds this continuation:
     * It is not stored again, the continuations of the other restore points are stored unconditionally.
     */
    @Test
    void testCopyStores() throws Exception {
        var transformed = transform();

        var loop0 = method(transformed, "loop$$_I_V$$0");
        assertThat(storedContinuations(loop0)).containsExactly("loop$$_I_V$$1");
        assertThat(comparisons(loop0)).isZero();

        var loop1 = method(transformed, "loop$$_I_V$$1");
        assertThat(storedContinuations(loop1)).containsExactly("loop$$_I_V$$0");
        assertThat(comparisons(loop1)).isZero();
    }

    /**
     * A copy contains just the code which is reachable from its restore point.
     */
    @Test
    void testDeadCode() throws Exception {
        var transformed = transform();

        var line0 = method(transformed, "line$$__V$$0");
        assertThat(calls(line0)).containsExactly("second");
        assertThat(storedContinuations(line0)).containsExactly("line$$__V$$1");

        var line1 = method(transformed, "line$$__V$$1");
        assertThat(calls(line1)).isEmpty();
        assertThat(storedContinuations(line1)).isEmpty();
    }

    //
    // Helper.
    //

    private ClassNode transform() throws IOException {
        var transformer = Strategies.FREQUENT6.getTransformer(new ClassInfoCacheASM(getClass().getClassLoader()));
        return readClass(transformer.transform(byteCode(Worker.class)));
    }

    private static MethodNode method(ClassNode clazz, String name) {
        return clazz.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<MethodNode> copies(ClassNode clazz, String name) {
        return clazz.methods.stream().filter(method -> method.name.startsWith(name + "$$")).toList();
    }

    /**
     * Does the method access "StackFrame.method" or dispatch via a switch?
     */
    private static boolean usesMethodIndex(MethodNode method) {
        for (var instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.name.equals("method") ||
                instruction instanceof TableSwitchInsnNode) {
                return true;
            }
        }
        return false;
    }

    /**
     * Names of the copies, whose continuations are stored by the method, in the order of the byte code.
     */
    private static List<String> storedContinuations(MethodNode method) {
        var result = new ArrayList<String>();
        for (var instruction : method.instructions) {
            if (instruction.getOpcode() == PUTFIELD && instruction instanceof FieldInsnNode field && field.name.equals("continuation")) {
                var constant = (ConstantDynamic) ((LdcInsnNode) instruction.getPrevious()).cst;
                result.add(((Handle) constant.getBootstrapMethodArgument(0)).getName());
            }
        }
        return result;
    }

    /**
     * Number of reference comparisons of the method.
     */
    private static int comparisons(MethodNode method) {
        var result = 0;
        for (var instruction : method.instructions) {
            if (instruction.getOpcode() == IF_ACMPEQ) {
                result++;
            }
        }
        return result;
    }

    /**
     * Names of the methods of the worker called by the method, in the order of the byte code.
     */
    private static List<String> calls(MethodNode method) {
        var result = new ArrayList<String>();
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode methodCall && methodCall.owner.endsWith("Worker")) {
                result.add(methodCall.name);
            }
        }
        return result;
    }

    static class Worker {
        int value;

        @Interruptible
        void loop(int count) {
            for (var i = 0; i < count; i++) {
                first();
                value++;
                second();
                value += 2;
            }
        }

        @Interruptible
        void line() {
            first();
            value++;
            second();
            value += 2;
        }

        @Interruptible
        void first() {
            interrupt();
            value++;
        }

        @Interruptible
        void second() {
            interrupt();
            value += 3;
        }

        @Interrupt
        void interrupt() {
            // Method call will be redirected to interrupt code.
        }
    }
}
