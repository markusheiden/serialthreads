package org.serialthreads.transformer.code;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.objectweb.asm.Opcodes.ACC_ABSTRACT;
import static org.objectweb.asm.Opcodes.ACC_PUBLIC;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.GOTO;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.ICONST_2;
import static org.objectweb.asm.Opcodes.IFEQ;
import static org.objectweb.asm.Opcodes.ILOAD;
import static org.objectweb.asm.Opcodes.IRETURN;
import static org.objectweb.asm.Opcodes.ISTORE;
import static org.objectweb.asm.Opcodes.POP;

/**
 * Test for {@link DeadCodeEliminator}.
 */
class DeadCodeEliminatorTest {
    private static final String OWNER = "Test";

    /**
     * Reachable code is kept as it is.
     */
    @Test
    void testEliminate_nothing() throws Exception {
        var method = method();
        var other = new LabelNode();
        method.instructions.add(new VarInsnNode(ILOAD, 0));
        method.instructions.add(new JumpInsnNode(IFEQ, other));
        method.instructions.add(new InsnNode(ICONST_1));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(other);
        method.instructions.add(new InsnNode(ICONST_0));
        method.instructions.add(new InsnNode(IRETURN));

        var removed = DeadCodeEliminator.eliminateDeadCode(OWNER, method);

        assertThat(removed).isZero();
        assertThat(opcodes(method)).containsExactly(ILOAD, IFEQ, ICONST_1, IRETURN, ICONST_0, IRETURN);
    }

    /**
     * A goto to the instruction directly following it is removed, other gotos are kept.
     */
    @Test
    void testEliminate_gotoNext() throws Exception {
        var method = method();
        var next = new LabelNode();
        var other = new LabelNode();
        var loop = new LabelNode();
        method.instructions.add(new VarInsnNode(ILOAD, 0));
        method.instructions.add(new JumpInsnNode(IFEQ, other));
        method.instructions.add(new JumpInsnNode(GOTO, next));
        method.instructions.add(new LabelNode());
        method.instructions.add(next);
        method.instructions.add(new InsnNode(ICONST_1));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(other);
        method.instructions.add(loop);
        method.instructions.add(new JumpInsnNode(GOTO, loop));

        var removed = DeadCodeEliminator.eliminateDeadCode(OWNER, method);

        assertThat(removed).isEqualTo(1);
        assertThat(opcodes(method)).containsExactly(ILOAD, IFEQ, ICONST_1, IRETURN, GOTO);
    }

    /**
     * Code after a return is removed, if it is not the target of a jump.
     */
    @Test
    void testEliminate_afterReturn() throws Exception {
        var method = method();
        var reachable = new LabelNode();
        var unreachable = new LabelNode();
        method.instructions.add(new JumpInsnNode(GOTO, reachable));
        method.instructions.add(unreachable);
        method.instructions.add(new InsnNode(ICONST_2));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(reachable);
        method.instructions.add(new InsnNode(ICONST_1));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(new InsnNode(ICONST_0));
        method.instructions.add(new InsnNode(IRETURN));

        var removed = DeadCodeEliminator.eliminateDeadCode(OWNER, method);

        // The goto is removed too, because it jumps to the instruction directly following it afterwards.
        assertThat(removed).isEqualTo(5);
        assertThat(opcodes(method)).containsExactly(ICONST_1, IRETURN);
        // Labels are kept.
        assertThat(method.instructions.contains(unreachable)).isTrue();
    }

    /**
     * Unreachable try catch blocks are removed including their handlers and the debug info of their locals.
     */
    @Test
    void testEliminate_tryCatchBlock() throws Exception {
        var method = method();
        var start = new LabelNode();
        var end = new LabelNode();
        var handler = new LabelNode();
        var handlerEnd = new LabelNode();
        method.instructions.add(new InsnNode(ICONST_1));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(start);
        method.instructions.add(new InsnNode(ICONST_2));
        method.instructions.add(new VarInsnNode(ISTORE, 1));
        method.instructions.add(end);
        method.instructions.add(new InsnNode(ICONST_2));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(handler);
        method.instructions.add(new InsnNode(POP));
        method.instructions.add(new InsnNode(ICONST_0));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(handlerEnd);
        method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, "java/lang/Exception"));
        method.localVariables.add(new LocalVariableNode("local", "I", null, end, handler, 1));

        var removed = DeadCodeEliminator.eliminateDeadCode(OWNER, method);

        assertThat(removed).isEqualTo(7);
        assertThat(opcodes(method)).containsExactly(ICONST_1, IRETURN);
        assertThat(method.tryCatchBlocks).isEmpty();
        assertThat(method.localVariables).isEmpty();
    }

    /**
     * Reachable try catch blocks and the debug info of their locals are kept.
     */
    @Test
    void testEliminate_reachableTryCatchBlock() throws Exception {
        var method = method();
        var start = new LabelNode();
        var end = new LabelNode();
        var handler = new LabelNode();
        var handlerEnd = new LabelNode();
        method.instructions.add(start);
        method.instructions.add(new VarInsnNode(ILOAD, 0));
        method.instructions.add(new VarInsnNode(ISTORE, 1));
        method.instructions.add(end);
        method.instructions.add(new InsnNode(ICONST_1));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(handler);
        method.instructions.add(new InsnNode(POP));
        method.instructions.add(new InsnNode(ICONST_0));
        method.instructions.add(new InsnNode(IRETURN));
        method.instructions.add(handlerEnd);
        method.instructions.add(new InsnNode(ICONST_2));
        method.instructions.add(new InsnNode(IRETURN));
        method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, "java/lang/Exception"));
        method.localVariables.add(new LocalVariableNode("local", "I", null, end, handler, 1));

        var removed = DeadCodeEliminator.eliminateDeadCode(OWNER, method);

        assertThat(removed).isEqualTo(2);
        assertThat(opcodes(method)).containsExactly(ILOAD, ISTORE, ICONST_1, IRETURN, POP, ICONST_0, IRETURN);
        assertThat(method.tryCatchBlocks).hasSize(1);
        assertThat(method.localVariables).hasSize(1);
    }

    /**
     * Methods without code are ignored.
     */
    @Test
    void testEliminate_abstract() throws Exception {
        var method = new MethodNode(ACC_PUBLIC | ACC_ABSTRACT, "test", "()V", null, null);

        var removed = DeadCodeEliminator.eliminateDeadCode(OWNER, method);

        assertThat(removed).isZero();
    }

    /**
     * Static method "int test(int)" with two locals.
     */
    private static MethodNode method() {
        var method = new MethodNode(ACC_PUBLIC | ACC_STATIC, "test", "(I)I", null, null);
        method.maxLocals = 2;
        method.maxStack = 1;
        method.localVariables = new ArrayList<>();
        return method;
    }

    /**
     * Opcodes of all instructions of the method.
     */
    private static List<Integer> opcodes(MethodNode method) {
        var result = new ArrayList<Integer>();
        for (var instruction : method.instructions) {
            if (instruction.getOpcode() >= 0) {
                result.add(instruction.getOpcode());
            }
        }

        return result;
    }
}
