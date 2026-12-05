package org.serialthreads.transformer.code;

import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;

import static org.objectweb.asm.tree.AbstractInsnNode.LABEL;

/**
 * Removes the unreachable code of a method.
 * <p>
 * The transformation makes code unreachable, e.g. the code following an interrupt in an original method
 * and the code preceding the first restore point in a copied method.
 */
public class DeadCodeEliminator {
    /**
     * Remove all unreachable instructions of a method.
     * Removes the try catch blocks and the debug info of the locals too,
     * which do not cover any instruction afterwards.
     *
     * @param owner
     *         Internal name of the class containing the method.
     * @param method
     *         Method to transform.
     * @return Number of removed instructions.
     * @throws AnalyzerException
     *         In case of incorrect byte code of the method.
     */
    public static int eliminateDeadCode(String owner, MethodNode method) throws AnalyzerException {
        if (method.instructions.size() == 0) {
            // Abstract and native methods have no code.
            return 0;
        }

        // The analyzer computes no frames for unreachable instructions.
        var frames = new Analyzer<>(new BasicInterpreter()).analyze(owner, method);
        var instructions = method.instructions.toArray();
        var removed = 0;
        for (var i = 0; i < instructions.length; i++) {
            var instruction = instructions[i];
            // Labels are kept, because try catch blocks and debug info may refer to them.
            if (frames[i] == null && instruction.getType() != LABEL) {
                method.instructions.remove(instruction);
                if (instruction.getOpcode() >= 0) {
                    removed++;
                }
            }
        }

        if (removed > 0) {
            // Empty ranges are not allowed for try catch blocks and are meaningless for the debug info of locals.
            method.tryCatchBlocks.removeIf(tryCatchBlock -> isEmpty(tryCatchBlock.start, tryCatchBlock.end));
            if (method.localVariables != null) {
                method.localVariables.removeIf(local -> isEmpty(local.start, local.end));
            }
        }

        return removed;
    }

    /**
     * Is there no instruction between both labels?
     *
     * @param start
     *         Start of the range.
     * @param end
     *         End of the range (exclusive).
     */
    // Identity is intended.
    @SuppressWarnings("ReferenceEquality")
    private static boolean isEmpty(LabelNode start, LabelNode end) {
        for (AbstractInsnNode instruction = start; instruction != null && instruction != end; instruction = instruction.getNext()) {
            if (instruction.getOpcode() >= 0) {
                return false;
            }
        }

        return true;
    }
}
