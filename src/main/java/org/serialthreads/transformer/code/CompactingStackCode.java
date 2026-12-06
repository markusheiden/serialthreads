package org.serialthreads.transformer.code;

import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;
import org.serialthreads.transformer.analyzer.ExtendedFrame;
import org.serialthreads.transformer.analyzer.ExtendedValue;
import org.serialthreads.transformer.strategies.MetaInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;

import static java.util.Objects.requireNonNull;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.GETFIELD;
import static org.serialthreads.transformer.code.MethodCode.isNotStatic;
import static org.serialthreads.transformer.code.MethodCode.isNotVoid;
import static org.serialthreads.transformer.code.ValueCodeFactory.code;
import static org.serialthreads.transformer.strategies.MetaInfo.TAG_TAIL_CALL;

/**
 * {@link ThreadCode} using compact storage of stack frames.
 * Locals are grouped per type and get "renumbered".
 */
public class CompactingStackCode extends AbstractStackCode {
    /**
     * Logger.
     */
    private static final Logger logger = LoggerFactory.getLogger(CompactingStackCode.class);

    @Override
    public InsnList captureFrame(MethodNode method, MethodInsnNode methodCall, MetaInfo metaInfo, int localFrame) {
        var instructions = new InsnList();
        if (!metaInfo.tags.contains(TAG_TAIL_CALL)) {
            var frameAfter = requireNonNull(metaInfo.frameAfter);
            saveStack(methodCall, frameAfter, localFrame, instructions);
            saveLocals(method, frameAfter, localFrame, instructions);
        }
        return instructions;
    }

    @Override
    public boolean capturesFrame(MethodNode method, MethodInsnNode methodCall, MetaInfo metaInfo) {
        if (metaInfo.tags.contains(TAG_TAIL_CALL)) {
            return false;
        }

        var frameAfter = requireNonNull(metaInfo.frameAfter);
        // The topmost element is a dummy return value, if the called method returns one.
        for (var stack = isNotVoid(methodCall) ? frameAfter.getStackSize() - 2 : frameAfter.getStackSize() - 1; stack >= 0; stack--) {
            if (isStackSaved(frameAfter, stack)) {
                return true;
            }
        }
        // Local 0 of non-static methods is not stored, because it always contains "this".
        for (int local = isNotStatic(method) ? 1 : 0, end = frameAfter.getLocals() - 1; local <= end; local++) {
            if (isLocalSaved(frameAfter, local)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Has the stack value to be saved?
     * Not, if the stack value is constant, stored in a (needed) local too or can be loaded again from "this".
     */
    private static boolean isStackSaved(ExtendedFrame frameAfter, int stack) {
        var value = (ExtendedValue) frameAfter.getStack(stack);
        return !value.isConstant() && frameAfter.getLowestNeededLocal(value) < 0 && !value.isFromThis();
    }

    /**
     * Has the local to be saved?
     * Only, if it is needed and its value is not stored in a lower needed local.
     */
    private static boolean isLocalSaved(ExtendedFrame frameAfter, int local) {
        return frameAfter.getLocal(local) instanceof ExtendedValue value &&
               frameAfter.getLowestNeededLocal(value) == local;
    }

    /**
     * Save stack.
     */
    private void saveStack(
            MethodInsnNode methodCall, ExtendedFrame frameAfter, int localFrame,
            InsnList instructions) {
        var isCallNotVoid = isNotVoid(methodCall);

        var stackIndexes = stackIndexes(frameAfter);
        // The topmost element is a dummy return value, if the called method returns one.
        for (var stack = isCallNotVoid ? frameAfter.getStackSize() - 2 : frameAfter.getStackSize() - 1; stack >= 0; stack--) {
            var code = code(frameAfter.getStack(stack));
            if (isStackSaved(frameAfter, stack)) {
                instructions.add(code.pushStack(stackIndexes[stack], localFrame));
            } else {
                // Just pop the value from stack.
                instructions.add(code.pop());
            }
        }
    }

    /**
     * Save locals (by type).
     */
    private void saveLocals(
            MethodNode method, ExtendedFrame frameAfter, int localFrame,
            InsnList instructions) {
        for (var code : ValueCodeFactory.CODES) {
            saveLocals(method, frameAfter, localFrame, code, instructions);
        }
    }

    private void saveLocals(
            MethodNode method, ExtendedFrame frameAfter, int localFrame, IValueCode code,
            InsnList instructions) {
        var isMethodNotStatic = isNotStatic(method);

        var pushLocals = new ArrayList<Integer>(frameAfter.getLocals());
        // Do not store local 0 for non-static methods, because it always contains "this".
        for (int local = isMethodNotStatic ? 1 : 0, end = frameAfter.getLocals() - 1; local <= end; local++) {
            var value = frameAfter.getLocal(local);
            if (code.isResponsibleFor(value.getType()) && isLocalSaved(frameAfter, local)) {
                pushLocals.add(local);
            }
        }

        for (int i = 0, last = pushLocals.size() - 1; i <= last; i++) {
            var local = pushLocals.get(i);
            var localCode = code(frameAfter.getLocal(local));
            instructions.add(localCode.pushLocal(local, i, i < last, localFrame));
        }
    }

    @Override
    public InsnList restoreFrame(MethodNode method, MethodInsnNode methodCall, MetaInfo metaInfo, int localFrame) {
        var instructions = new InsnList();
        if (!metaInfo.tags.contains(TAG_TAIL_CALL)) {
            var frameAfter = requireNonNull(metaInfo.frameAfter);
            restoreLocals(method, frameAfter, localFrame, instructions);
            restoreStack(methodCall, frameAfter, localFrame, instructions);
        }
        return instructions;
    }

    /**
     * Restore locals (by type).
     */
    private void restoreLocals(
            MethodNode method, ExtendedFrame frameAfter, int localFrame,
            InsnList instructions) {
        for (var code : ValueCodeFactory.CODES) {
            restoreLocals(method, frameAfter, localFrame, code, instructions);
        }
    }

    private void restoreLocals(
            MethodNode method, ExtendedFrame frameAfter, int localFrame, IValueCode code,
            InsnList instructions) {
        var isMethodNotStatic = isNotStatic(method);

        var popLocals = new ArrayList<Integer>();
        var copyLocals = new InsnList();
        // Do not restore local 0 for non-static methods, because it always contains "this".
        for (int local = isMethodNotStatic ? 1 : 0, end = frameAfter.getLocals() - 1; local <= end; local++) {
            var value = frameAfter.getLocal(local);
            if (code.isResponsibleFor(value.getType())) {
                var extendedValue = (ExtendedValue) value;
                // Ignore not needed locals.
                var lowestLocal = frameAfter.getLowestNeededLocal(extendedValue);
                if (local == lowestLocal) {
                    // Normal case -> Pop local from frameAfter.
                    popLocals.add(local);
                } else if (lowestLocal >= 0) {
                    // The value of the local is held in a lower local too -> copy.
                    logger.debug("        Detected codes with the same value: {}/{}", lowestLocal, local);
                    copyLocals.add(code(extendedValue).load(lowestLocal));
                    copyLocals.add(code(extendedValue).store(local));
                }
                // else: The local is not needed -> No restore needed.
            }
        }

        // First restore not duplicated locals, if any.
        for (int i = 0, last = popLocals.size() - 1; i <= last; i++) {
            var local = popLocals.get(i);
            var localCode = code(frameAfter.getLocal(local));
            instructions.add(localCode.popLocal(local, i, i < last, localFrame));
        }

        // Then restore duplicated locals.
        instructions.add(copyLocals);
    }

    /**
     * Restore stack.
     */
    private void restoreStack(
            MethodInsnNode methodCall, ExtendedFrame frameAfter, int localFrame,
            InsnList instructions) {
        var isCallNotVoid = isNotVoid(methodCall);

        var stackIndexes = stackIndexes(frameAfter);
        // The topmost element is a dummy return value, if the called method is not a void method.
        for (int stack = 0, end = isCallNotVoid ? frameAfter.getStackSize() - 1 : frameAfter.getStackSize(); stack < end; stack++) {
            var value = (ExtendedValue) frameAfter.getStack(stack);
            var lowestLocal = frameAfter.getLowestNeededLocal(value);
            if (value.isConstant()) {
                // The stack value is constant -> push constant.
                logger.debug("        Detected constant value on stack: {} / value {}", value, value.getConstant());
                instructions.add(code(value).push(value.getConstant()));
            } else if (lowestLocal >= 0) {
                // The stack value was already stored in local variable -> load local.
                logger.debug("        Detected value of local on stack: {} / local {}", value, lowestLocal);
                instructions.add(code(value).load(lowestLocal));
            } else if (value.isFromThis()) {
                // The stack value is "this" or a final field of "this" -> load it again.
                logger.debug("        Detected value from this on stack: {}", value);
                instructions.add(loadFromThis(value));
            } else {
                // Normal case -> pop stack from frameAfter.
                instructions.add(code(value).popStack(stackIndexes[stack], localFrame));
            }
        }
    }

    /**
     * Load a value again, which is "this" or has been loaded from "this" via a chain of final fields.
     *
     * @param value
     *         Value.
     */
    private InsnList loadFromThis(ExtendedValue value) {
        var instructions = new InsnList();
        instructions.add(new VarInsnNode(ALOAD, 0));
        for (var field : value.getThisFields()) {
            instructions.add(new FieldInsnNode(GETFIELD, field.owner(), field.name(), field.desc()));
        }
        return instructions;
    }

    /**
     * Compute index of all stack elements in typed stack arrays.
     *
     * @param frame
     *         Frame.
     * @return Array stack element -> stack element index.
     */
    private int[] stackIndexes(Frame<?> frame) {
        var result = new int[frame.getStackSize()];
        Arrays.fill(result, -1);
        for (var code : ValueCodeFactory.CODES) {
            for (int stack = 0, end = frame.getStackSize(), i = 0; stack < end; stack++) {
                var value = (BasicValue) frame.getStack(stack);
                if (code.isResponsibleFor(value.getType())) {
                    result[stack] = i++;
                }
            }
        }

        return result;
    }
}
