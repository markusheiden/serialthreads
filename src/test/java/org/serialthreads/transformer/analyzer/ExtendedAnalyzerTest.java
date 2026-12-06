package org.serialthreads.transformer.analyzer;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Frame;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.GOTO;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IFEQ;
import static org.objectweb.asm.Opcodes.ILOAD;
import static org.objectweb.asm.Opcodes.IRETURN;
import static org.objectweb.asm.Opcodes.ISTORE;
import static org.objectweb.asm.Opcodes.NOP;
import static org.objectweb.asm.Type.DOUBLE_TYPE;
import static org.objectweb.asm.Type.INT_TYPE;
import static org.objectweb.asm.Type.LONG_TYPE;
import static org.objectweb.asm.tree.analysis.BasicValue.DOUBLE_VALUE;
import static org.objectweb.asm.tree.analysis.BasicValue.INT_VALUE;
import static org.objectweb.asm.tree.analysis.BasicValue.LONG_VALUE;
import static org.objectweb.asm.tree.analysis.BasicValue.UNINITIALIZED_VALUE;
import static org.serialthreads.transformer.analyzer.ExtendedVerifierTest.verifier;

/**
 * Test for {@link ExtendedAnalyzer}.
 */
class ExtendedAnalyzerTest {
    /**
     * Analyzer instance for testing.
     */
    private final ExtendedAnalyzer analyzer = new ExtendedAnalyzer(verifier());

    /**
     * Test for {@link ExtendedAnalyzer#newFrame(int, int)}.
     */
    @Test
    void testNewFrame_ii() {
        var frame = analyzer.newFrame(2, 2);

        frame.setLocal(0, UNINITIALIZED_VALUE);
        frame.setLocal(1, INT_VALUE);
        assertThat(frame.getLocal(0)).isEqualTo(UNINITIALIZED_VALUE);
        assertThat(frame.getLocal(1)).isEqualTo(ExtendedValue.valueInLocal(INT_TYPE, 1));
        assertThat(frame.getLocals()).isEqualTo(2);

        frame.push(LONG_VALUE);
        frame.push(DOUBLE_VALUE);
        assertThat(frame.getStack(0)).isEqualTo(ExtendedValue.value(LONG_TYPE));
        assertThat(frame.getStack(1)).isEqualTo(ExtendedValue.value(DOUBLE_TYPE));
        assertThat(frame.getStackSize()).isEqualTo(2);

        assertThatExceptionOfType(IndexOutOfBoundsException.class)
                .as("Expected max stack = 2")
                .isThrownBy(() -> frame.push(INT_VALUE));
    }

    /**
     * Test for {@link ExtendedAnalyzer#newFrame(Frame)}.
     */
    @Test
    void testNewFrame_frame() {
        var src = new ExtendedFrame(2, 2);
        src.setLocal(0, UNINITIALIZED_VALUE);
        src.setLocal(1, INT_VALUE);
        src.push(LONG_VALUE);
        src.push(DOUBLE_VALUE);

        var frame = analyzer.newFrame(src);

        assertThat(frame.getLocal(0)).isEqualTo(UNINITIALIZED_VALUE);
        assertThat(frame.getLocal(1)).isEqualTo(ExtendedValue.valueInLocal(INT_TYPE, 1));
        assertThat(frame.getLocals()).isEqualTo(2);

        assertThat(frame.getStack(0)).isEqualTo(ExtendedValue.value(LONG_TYPE));
        assertThat(frame.getStack(1)).isEqualTo(ExtendedValue.value(DOUBLE_TYPE));
        assertThat(frame.getStackSize()).isEqualTo(2);

        assertThatExceptionOfType(IndexOutOfBoundsException.class)
                .as("Expected max stack = 2")
                .isThrownBy(() -> frame.push(INT_VALUE));
    }

    /**
     * Test for backward flow analysis with simple byte code.
     */
    @Test
    void testBackflow_simple() throws Exception {
        var method = new MethodNode(0, "test", "()I", null, new String[0]);
        method.maxLocals = 4;
        method.maxStack = 1;
        var instructions = method.instructions;

        var label1 = new LabelNode();
        var label2 = new LabelNode();

        // 0: Define local1, local2 and local3.
        instructions.add(new InsnNode(ICONST_1));
        instructions.add(new VarInsnNode(ISTORE, 1));
        instructions.add(new InsnNode(ICONST_1));
        instructions.add(new VarInsnNode(ISTORE, 2));
        instructions.add(new InsnNode(ICONST_1));
        instructions.add(new VarInsnNode(ISTORE, 3));

        instructions.add(new InsnNode(ICONST_0));
        // 7: (Pseudo) conditional branch -> at this point local1, local2 and local3 are needed for the remaining code.
        instructions.add(new JumpInsnNode(IFEQ, label2));

        // 8: Usage of local2 -> at this point just local2 and local1 are needed for the remaining code.
        instructions.add(new VarInsnNode(ILOAD, 2));
        instructions.add(new VarInsnNode(ISTORE, 2));
        instructions.add(new JumpInsnNode(GOTO, label1));

        instructions.add(label2);
        // 12: Usage of local3 -> at this point just local3 and local1 are needed for the remaining code.
        instructions.add(new VarInsnNode(ILOAD, 3));
        instructions.add(new VarInsnNode(ISTORE, 3));

        instructions.add(label1);
        // 15: Return local1 -> at this point just local1 is needed for the remaining code.
        instructions.add(new VarInsnNode(ILOAD, 1));
        instructions.add(new InsnNode(IRETURN));

        var frames = analyzer.analyze("Test", method);

        // Check that at instruction 15 just local 1 is declared as needed for the remaining code.
        assertThat(requireNonNull(frames[15]).neededLocals).containsOnly(1);
        // Check that at instruction 8 just locals 1 & 2 are declared as needed for the remaining code.
        assertThat(requireNonNull(frames[8]).neededLocals).containsOnly(1, 2);
        // Check that at instruction 12 just locals 1 & 3 are declared as needed for the remaining code.
        assertThat(requireNonNull(frames[12]).neededLocals).containsOnly(1, 3);

        // Check that at instruction 7 (merge point) locals 1, 2 & 3 are declared as needed for the remaining code.
        assertThat(requireNonNull(frames[7]).neededLocals).containsOnly(1, 2, 3);
    }

    /**
     * Test for backward flow analysis with an endless loop.
     */
    @Test
    void testBackflow_endless() throws Exception {
        var method = new MethodNode(0, "test", "()I", null, new String[0]);
        method.maxLocals = 3;
        method.maxStack = 1;
        var instructions = method.instructions;

        var label1 = new LabelNode();

        // 0: Define local1 and local2.
        instructions.add(new InsnNode(ICONST_1));
        instructions.add(new VarInsnNode(ISTORE, 1));
        instructions.add(new InsnNode(ICONST_1));
        instructions.add(new VarInsnNode(ISTORE, 2));

        instructions.add(label1);
        // 5: Usage of local1 -> at this point just local1 is needed for the remaining code.
        instructions.add(new VarInsnNode(ILOAD, 1));
        instructions.add(new VarInsnNode(ISTORE, 1));
        instructions.add(new JumpInsnNode(GOTO, label1));

        var frames = analyzer.analyze("Test", method);

        // Check that at instruction 5 local 1 is declared as needed for the remaining code.
        assertThat(requireNonNull(frames[5]).neededLocals).containsOnly(1);
    }

    /**
     * Test for backward flow analysis that ensures that locals are just considered as needed the shortest possible range.
     */
    @Test
    void testBackflow_minimumNeededLocals() throws Exception {
        var method = new MethodNode(0, "test", "()I", null, new String[0]);
        method.maxLocals = 2;
        method.maxStack = 1;
        var instructions = method.instructions;

        instructions.add(new InsnNode(ICONST_1));
        instructions.add(new VarInsnNode(ISTORE, 1));
        instructions.add(new VarInsnNode(ILOAD, 1));
        instructions.add(new InsnNode(IRETURN));

        var frames = analyzer.analyze("Test", method);

        // Before ICONST_1.
        assertThat(requireNonNull(frames[0]).neededLocals).isEmpty();
        // Before ISTORE 1: Local 1 is overwritten -> Local 1 is not needed here and before.
        assertThat(requireNonNull(frames[1]).neededLocals).isEmpty();
        // Before ILOAD 1: Local 1 is used -> Local 1 is needed.
        assertThat(requireNonNull(frames[2]).neededLocals).containsOnly(1);
        // Before IRETURN.
        assertThat(requireNonNull(frames[3]).neededLocals).isEmpty();
    }

    /**
     * Test for backward flow analysis, that a local which is just incremented is needed:
     * An increment reads its local before writing it.
     */
    @Test
    void testBackflow_increment() throws Exception {
        var method = new MethodNode(0, "test", "()V", null, new String[0]);
        method.maxLocals = 2;
        method.maxStack = 1;
        var instructions = method.instructions;

        var label1 = new LabelNode();

        // 0: Define local1.
        instructions.add(new InsnNode(ICONST_0));
        instructions.add(new VarInsnNode(ISTORE, 1));

        instructions.add(label1);
        // 3: Endless loop which just increments local1, e.g. for (var i = 0; ; i++) {}.
        instructions.add(new InsnNode(NOP));
        instructions.add(new IincInsnNode(1, 1));
        instructions.add(new JumpInsnNode(GOTO, label1));

        var frames = analyzer.analyze("Test", method);

        // Before ISTORE 1: Local 1 is overwritten -> Local 1 is not needed.
        assertThat(requireNonNull(frames[1]).neededLocals).isEmpty();
        // Before NOP: Local 1 will be incremented -> Local 1 is needed.
        assertThat(requireNonNull(frames[3]).neededLocals).containsOnly(1);
        // Before IINC 1: Local 1 is read -> Local 1 is needed.
        assertThat(requireNonNull(frames[4]).neededLocals).containsOnly(1);
        // Before GOTO: Local 1 will be incremented again -> Local 1 is needed.
        assertThat(requireNonNull(frames[5]).neededLocals).containsOnly(1);
    }

    /**
     * Test that the locals and the constant of a value are merged at control flow joins,
     * even if the type of the value does not change.
     */
    @Test
    void testMerge_localsAndConstant() throws Exception {
        var method = new MethodNode(ACC_STATIC, "test", "(I)I", null, new String[0]);
        method.maxLocals = 3;
        method.maxStack = 1;
        var instructions = method.instructions;

        var label = new LabelNode();

        // 0: local1 = 1, local2 = local1 -> the value of local 2 is constant and held in local 1 too.
        instructions.add(new InsnNode(ICONST_1));
        instructions.add(new VarInsnNode(ISTORE, 1));
        instructions.add(new VarInsnNode(ILOAD, 1));
        instructions.add(new VarInsnNode(ISTORE, 2));

        // 4: Conditional branch.
        instructions.add(new VarInsnNode(ILOAD, 0));
        instructions.add(new JumpInsnNode(IFEQ, label));

        // 6: Modify local 1 and local 2 -> local 2 is no more constant and no more held in local 1.
        instructions.add(new VarInsnNode(ILOAD, 0));
        instructions.add(new VarInsnNode(ISTORE, 2));
        instructions.add(new VarInsnNode(ILOAD, 0));
        instructions.add(new VarInsnNode(ISTORE, 1));

        instructions.add(label);
        // 11: Return local2.
        instructions.add(new VarInsnNode(ILOAD, 2));
        instructions.add(new InsnNode(IRETURN));

        var frames = analyzer.analyze("Test", method);

        // Before the branch the value of local 2 is the constant 1 and held in local 1 too.
        var before = (ExtendedValue) requireNonNull(frames[4]).getLocal(2);
        assertThat(before.isConstant()).isTrue();
        assertThat(before.getLocals()).containsOnly(1, 2);

        // At the merge point this is just true for one of the two paths.
        var merged = (ExtendedValue) requireNonNull(frames[11]).getLocal(2);
        assertThat(merged.isConstant()).isFalse();
        assertThat(merged.getLocals()).containsOnly(2);
    }
}
