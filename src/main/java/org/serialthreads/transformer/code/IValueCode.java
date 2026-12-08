package org.serialthreads.transformer.code;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Value specific code generation.
 */
public interface IValueCode {
    /**
     * Is this type compatible with another type?
     *
     * @param type
     *         Type.
     */
    boolean isCompatibleWith(Type type);

    /**
     * Is this code responsible for handling the given type?
     *
     * @param type
     *         Type.
     */
    boolean isResponsibleFor(@Nullable Type type);

    //
    // Stack.
    //

    /**
     * Generate code to capture the top stack element to a frame. The frame is expected to be already on the top of the
     * stack. The stack element to push is expected to be the element under the frame.
     *
     * @param index
     *         Index of stack element among stack elements of the same type.
     * @param localFrame
     *         Frame to push to.
     */
    InsnList pushStack(int index, int localFrame);

    /**
     * Generate code to restore a stack element from a frame. The frame is expected to be already on the top of the
     * stack.
     *
     * @param index
     *         Index of stack element among stack elements of the same type.
     * @param localFrame
     *         Frame to pop from.
     */
    InsnList popStack(int index, int localFrame);

    //
    // Locals.
    //

    /**
     * Generate code to capture a local to a frame.
     *
     * @param local
     *         Number of local.
     * @param index
     *         Index of local among locals of the same type.
     * @param more
     *         Are there any more values to capture?
     * @param localFrame
     *         Frame to push to.
     */
    InsnList pushLocal(int local, int index, boolean more, int localFrame);

    /**
     * Generate code to restore a local from a frame.
     *
     * @param local
     *         Number of local.
     * @param index
     *         Index of local among locals of the same type.
     * @param more
     *         Are there any more values to restore?
     * @param localFrame
     *         Frame to pop from.
     */
    InsnList popLocal(int local, int index, boolean more, int localFrame);

    //
    // Return value.
    //

    /**
     * Generate code to capture the current stack as a return value into the thread.
     *
     * @param localThread
     *         Local with thread.
     */
    InsnList pushReturnValue(int localThread);

    /**
     * Generate code to capture the current stack as a return value into the thread. Expects thread on the stack.
     */
    InsnList pushReturnValue();

    /**
     * Generate code to restore the return value from a frame.
     *
     * @param localThread
     *         Local with thread.
     */
    InsnList popReturnValue(int localThread);

    /**
     * Generate code to restore the return value from a frame. Expects thread on the stack.
     */
    InsnList popReturnValue();

    /**
     * Generate code to capture the current stack as a return value into a frame. Expects the frame on the stack.
     * For strategies which pass return values via the frame of the caller instead of the thread.
     */
    InsnList pushFrameReturnValue();

    /**
     * Generate code to store a value as return value into a frame. Expects the frame and then the value on the stack.
     * For return values which can be pushed after the frame, this avoids swapping both.
     */
    InsnList setFrameReturnValue();

    /**
     * Generate code to restore the return value from a frame.
     * For strategies which pass return values via the frame of the caller instead of the thread.
     *
     * @param localFrame
     *         Local with the frame of the caller.
     */
    InsnList popFrameReturnValue(int localFrame);

    //
    // Instructions.
    //

    /**
     * Push value from local onto stack.
     *
     * @param i
     *         Number of local variable.
     */
    VarInsnNode load(int i);

    /**
     * Pop value from stack into local.
     *
     * @param i
     *         Number of local variable.
     */
    VarInsnNode store(int i);

    /**
     * Copy a local into another local.
     *
     * @param from
     *         Number of local variable to copy from.
     * @param to
     *         Number of local variable to copy to.
     */
    InsnList move(int from, int to);

    /**
     * Pop value from stack.
     */
    AbstractInsnNode pop();

    /**
     * Push null value on stack.
     */
    AbstractInsnNode pushNull();

    /**
     * Push value on stack.
     *
     * @param value
     *         Value.
     */
    AbstractInsnNode push(@Nullable Object value);

    /**
     * Return statement. Returns null value (if not void).
     */
    InsnList returnNull();
}
