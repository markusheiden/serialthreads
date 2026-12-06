package org.serialthreads.transformer.strategies.frequent3;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.code.LocalVariablesShifter;
import org.serialthreads.transformer.strategies.AbstractMethodTransformer;
import org.serialthreads.transformer.strategies.MetaInfo;

import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IFEQ;
import static org.objectweb.asm.Opcodes.IFNE;
import static org.objectweb.asm.Opcodes.IRETURN;
import static org.objectweb.asm.Opcodes.RETURN;
import static org.objectweb.asm.Type.BOOLEAN_TYPE;
import static org.objectweb.asm.Type.VOID;
import static org.serialthreads.transformer.code.MethodCode.escapeForMethodName;
import static org.serialthreads.transformer.code.MethodCode.firstLocal;
import static org.serialthreads.transformer.code.MethodCode.isNotVoid;
import static org.serialthreads.transformer.code.MethodCode.isRun;
import static org.serialthreads.transformer.code.MethodCode.isSelfCall;
import static org.serialthreads.transformer.code.MethodCode.isStatic;
import static org.serialthreads.transformer.code.MethodCode.methodName;
import static org.serialthreads.transformer.code.MethodCode.returnInstructions;
import static org.serialthreads.transformer.code.ValueCodeFactory.code;
import static org.serialthreads.transformer.strategies.MetaInfo.TAG_INTERRUPT;

/**
 * Base class for method transformers of {@link FrequentInterruptsTransformer3}.
 */
abstract class MethodTransformer extends AbstractMethodTransformer {
    /**
     * Local holding the thread.
     */
    protected final int localThread;

    /**
     * Local holding the previous frame.
     */
    protected final int localPreviousFrame;

    /**
     * Local holding the current frame.
     */
    protected final int localFrame;

    /**
     * Constructor.
     *
     * @param clazz
     *         Class to transform.
     * @param method
     *         Method to transform.
     * @param classInfoCache
     *         Class cache to use.
     */
    protected MethodTransformer(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache) {
        super(clazz, method, classInfoCache);

        this.localThread = local(0);
        this.localPreviousFrame = local(1);
        this.localFrame = local(2);
    }

    /**
     * Shift index of the locals to get place for the three needed new locals.
     * Local 0: thread, local 1: previous frame, local 2: current frame.
     */
    protected void shiftLocals() {
        LocalVariablesShifter.shift(firstLocal(method), 3, method);
    }

    /**
     * Add names for added locals.
     */
    protected void nameLocals() {
        nameLocal(localThread, THREAD_IMPL_DESC, "thread");
        nameLocal(localPreviousFrame, FRAME_IMPL_DESC, "previousFrame");
        nameLocal(localFrame, FRAME_IMPL_DESC, "frame");
    }

    /**
     * Change the name of a copied method.
     * Computes a unique name based on the name and the descriptor.
     *
     * @param name
     *         Name of method.
     * @param desc
     *         Parameters.
     * @return Changed name.
     */
    protected String changeCopyName(String name, String desc) {
        return name + "$$" + escapeForMethodName(desc) + "$$";
    }

    /**
     * Change the parameters of a copied method to (Thread, Frame).
     *
     * @param desc
     *         Parameters.
     * @return Changed parameters.
     */
    protected String changeCopyDesc(String desc) {
        return "(" + THREAD_IMPL_DESC + FRAME_IMPL_DESC + ")" + BOOLEAN_TYPE;
    }

    /**
     * Change parameters of a method.
     * Inserts thread and frame as additional parameters at the end.
     *
     * @param desc
     *         Parameters.
     * @return Changed parameters.
     */
    protected String changeDesc(String desc) {
        var index = desc.indexOf(")");
        return desc.substring(0, index) + THREAD_IMPL_DESC + FRAME_IMPL_DESC + ")" + BOOLEAN_TYPE;
    }

    /**
     * Additionally push thread and previous frame arguments onto the stack for all interruptible method calls.
     * Alters the method descriptor to reflect these changes.
     */
    protected void addThreadAndFrame() {
        var instructions = method.instructions;

        for (var methodCall : interruptibleMethodCalls) {
            if (!classInfoCache.isInterrupt(methodCall)) {
                instructions.insertBefore(methodCall, new VarInsnNode(ALOAD, localThread));
                instructions.insertBefore(methodCall, new VarInsnNode(ALOAD, localFrame));
                methodCall.desc = changeDesc(methodCall.desc);
            }
        }
    }

    /**
     * Replace returns with void returns.
     * The return value will be captured in the previous frame.
     */
    protected void replaceReturns() {
        logger.debug("      Replacing returns");

        var returnType = Type.getReturnType(method.desc);
        for (var returnInstruction : returnInstructions(method)) {
            // A return after a tail call needs no special handling:
            // The capture code of the tail call returns on its own, the return value has already been saved into the thread.
            // So this return will only be reached by other method calls or instructions, if at all.
            var replacement = new InsnList();
            if (returnType.getSort() != VOID) {
                // Save return value into the thread.
                replacement.add(code(returnType).pushReturnValue(localThread));
            }
            replacement.add(methodReturn(false));

            replace(returnInstruction, replacement);
        }
    }

    //
    // Capture and restore code inserted after method calls.
    //

    @Override
    protected LabelNode createCaptureAndRestoreCode(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore) {
        if (metaInfo.tags.contains(TAG_INTERRUPT)) {
            return createCaptureAndRestoreCodeForInterrupt(methodCall, metaInfo, position, restore);
        } else if (isTailCall(metaInfo)) {
            return createCaptureAndRestoreCodeForMethodTail(methodCall, metaInfo, position, restore);
        } else {
            return createCaptureAndRestoreCodeForMethod(methodCall, metaInfo, position, restore);
        }
    }

    /**
     * Insert frame capturing and restore code for interrupts.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     * @param metaInfo
     *         Meta information about method call.
     * @param position
     *         Position of method call in method.
     * @param restore
     *         Generate restore code too?.
     * @return Label to restore code, or null, if no restore code has been generated.
     */
    protected LabelNode createCaptureAndRestoreCodeForInterrupt(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore) {
        logger.debug("      Creating capture code for interrupt");

        var instructions = new InsnList();

        // Remove the owner of the replaced interrupt method call, if any.
        instructions.add(popOwner(methodCall));
        // Get the frame, if that has not already been done at the start of the method.
        instructions.add(getFrameForInterrupt());
        // Capture frame and return early.
        instructions.add(threadCode.captureFrame(method, methodCall, metaInfo, localFrame));
        // frame.method = position;
        instructions.add(setMethod(localFrame, position));
        // We are serializing.
        instructions.add(methodReturn(true));

        // Restore code to continue.
        var restoreLabel = new LabelNode();
        if (restore) {
            instructions.add(restoreLabel);

            // Restore frame.
            instructions.add(threadCode.restoreFrame(method, methodCall, metaInfo, localFrame));
            // Continue.
        }

        // Replace dummy call of interrupt method by capture and restore code.
        replace(methodCall, instructions);

        return restoreLabel;
    }

    /**
     * Get the frame of the method right before capturing it at an interrupt.
     * Just needed by methods which do not get their frame at their start.
     */
    protected InsnList getFrameForInterrupt() {
        return new InsnList();
    }

    /**
     * Is the frame of the method used by its interrupts only?
     * That is the case, if all interruptible method calls are interrupts:
     * All other method calls get the frame of the method to find their own frame.
     */
    protected final boolean isFrameUsedByInterruptsOnly() {
        for (var methodCall : interruptibleMethodCalls) {
            if (!metaInfo(methodCall).tags.contains(TAG_INTERRUPT)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Insert frame capturing and restore code after method calls.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     * @param metaInfo
     *         Meta information about method call.
     * @param position
     *         Position of method call in method.
     * @param restore
     *         Generate restore code too?.
     * @return Label to restore code, or null, if no restore code has been generated.
     */
    protected LabelNode createCaptureAndRestoreCodeForMethod(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore) {
        logger.debug("      Creating capture code for method call to {}", methodName(methodCall));

        var normal = new LabelNode();
        var serializing = new LabelNode();

        var instructions = new InsnList();

        // If not serializing "GOTO" normal.
        instructions.add(new JumpInsnNode(IFEQ, normal));

        // Capture frame and return early.
        instructions.add(threadCode.captureFrame(method, methodCall, metaInfo, localFrame));
        // frame.method = position;
        instructions.add(setMethod(localFrame, position));

        // We are already serializing.
        instructions.add(serializing);
        instructions.add(methodReturn(true));

        // Restore code to continue.
        var restoreLabel = new LabelNode();
        if (restore) {
            instructions.add(restoreLabel);

            // Call interrupted method.
            instructions.add(callCopyMethod(methodCall, metaInfo));
            // If serializing, return early, the frame already has been captured.
            instructions.add(new JumpInsnNode(IFNE, serializing));

            // Restore stack "under" the returned value, if any.
            instructions.add(threadCode.restoreFrame(method, methodCall, metaInfo, localFrame));
            // Continue.
        }

        // Normal execution.
        instructions.add(normal);
        // Restore return value of call, if any.
        if (isNotVoid(methodCall)) {
            instructions.add(code(Type.getReturnType(methodCall.desc)).popReturnValue(localThread));
        }

        // Insert capture code.
        method.instructions.insert(methodCall, instructions);

        return restoreLabel;
    }

    /**
     * Insert frame capturing and restore code after method tail calls.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     * @param metaInfo
     *         Meta information about method call.
     * @param position
     *         Position of method call in method.
     * @param restore
     *         Generate restore code too?.
     * @return Label to restore code, or null, if no restore code has been generated.
     */
    private LabelNode createCaptureAndRestoreCodeForMethodTail(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore) {
        logger.debug("      Creating capture code for method tail call to {}", methodName(methodCall));

        var instructions = new InsnList();

        // Early exit for tail calls.
        // The return value does not need to be restored, because it has already been stored by the method call.

        // frame.method = position;
        instructions.add(setMethod(localFrame, position));
        // The serializing flag is already on the stack from the method call.
        // return serializing;
        instructions.add(methodReturn(null));

        // Restore code to continue.
        var restoreLabel = new LabelNode();
        if (restore) {
            instructions.add(restoreLabel);

            // Call interrupted method.
            instructions.add(callCopyMethod(methodCall, metaInfo));
            // Early exit for tail calls.
            // The return value does not need to be restored, because it has already been stored by the cloned call.
            // The serializing flag is already on the stack from the cloned call.
            instructions.add(methodReturn(null));
        }

        // Insert capture code.
        method.instructions.insert(methodCall, instructions);

        return restoreLabel;
    }

    /**
     * Call copy method.
     *
     * @param methodCall
     *         Method call to call copy of.
     * @param metaInfo
     *         Meta information about method call.
     */
    private InsnList callCopyMethod(MethodInsnNode methodCall, MetaInfo metaInfo) {
        var callCopyMethod = (MethodInsnNode) methodCall.clone(null);
        callCopyMethod.name = changeCopyName(methodCall.name, methodCall.desc);
        callCopyMethod.desc = changeCopyDesc(methodCall.desc);

        var instructions = new InsnList();

        // Push owner onto stack.
        instructions.add(pushOwner(methodCall, metaInfo, localFrame));
        // Push thread and frame (as arguments) onto stack.
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        // Call interrupted method.
        instructions.add(callCopyMethod);

        return instructions;
    }

    /**
     * Does the method need a frame for storing its state?.
     * <p>
     * A frame is not needed, if there is just one interruptible method call (-> no need to store the method index),
     * and this call needs no frame, see {@link #isFramelessInterrupt} and {@link #isFramelessTailCall}.
     */
    protected final boolean needsFrame() {
        if (interruptibleMethodCalls.isEmpty()) {
            return false;
        }
        if (interruptibleMethodCalls.size() > 1) {
            return true;
        }

        var methodCall = interruptibleMethodCalls.getFirst();
        var metaInfo = metaInfo(methodCall);
        return !isFramelessInterrupt(methodCall, metaInfo) &&
               !isFramelessTailCall(methodCall, metaInfo);
    }

    /**
     * Is the method call an interrupt which needs no frame?
     * That is the case, if it captures nothing: Neither locals nor the stack have to be stored.
     * The owner of an interrupt is never stored.
     *
     * @param methodCall
     *         Method call.
     * @param metaInfo
     *         Meta information about method call.
     */
    private boolean isFramelessInterrupt(MethodInsnNode methodCall, MetaInfo metaInfo) {
        return metaInfo.tags.contains(TAG_INTERRUPT) &&
               !threadCode.capturesFrame(method, methodCall, metaInfo);
    }

    /**
     * Is the method call a tail call which needs no frame?
     * A tail call needs no storing of locals and stack.
     * If it is a static or a self call, the owner of the called method has not to be stored too.
     *
     * @param methodCall
     *         Method call.
     * @param metaInfo
     *         Meta information about method call.
     */
    private boolean isFramelessTailCall(MethodInsnNode methodCall, MetaInfo metaInfo) {
        return isTailCall(metaInfo) &&
               (isStatic(methodCall) || isSelfCall(method, methodCall, metaInfo));
    }

    /**
     * {@inheritDoc}
     * <p>
     * Here: Does the method have to store its owner into the previous frame?
     * The caller needs the owner to call this method again when restoring.
     * <p>
     * The owner is not required, if one of the following conditions applies:
     * - The method is static (-> no owner).
     * - The method has no interruptible method calls (-> never captures, so it is never restored).
     * - The method needs no frame and its tail call is a self call:
     * The called method gets the same previous frame and has the same owner,
     * so it stores the owner on its own, if it is able to capture.
     */
    @Override
    protected final boolean requiresOwner() {
        if (!super.requiresOwner() || interruptibleMethodCalls.isEmpty()) {
            return false;
        }
        if (needsFrame()) {
            return true;
        }

        var methodCall = interruptibleMethodCalls.getFirst();
        var metaInfo = metaInfo(methodCall);
        // Interrupts and static tail calls have no called method which stores the owner.
        return !isTailCall(metaInfo) ||
               !isSelfCall(method, methodCall, metaInfo);
    }

    //
    //
    //

    /**
     * Create return instruction for method.
     *
     * @param serializing
     *         Serializing flag. Null means the serializing flag is already on the stack.
     */
    private InsnList methodReturn(@Nullable Boolean serializing) {
        var instructions = new InsnList();
        if (isRun(clazz, method, classInfoCache)) {
            instructions.add(new InsnNode(RETURN));
        } else if (serializing != null) {
            instructions.add(new InsnNode(serializing ? ICONST_1 : ICONST_0));
            instructions.add(new InsnNode(IRETURN));
        } else {
            // Serializing flag is already on the stack.
            instructions.add(new InsnNode(IRETURN));
        }
        return instructions;
    }

    /**
     * Fix maxs of method.
     * These do not have to be exact (but may not be too small!), because it is just for debugging purposes.
     */
    protected void fixMaxs() {
        method.maxLocals += 1;
        // TODO 2009-10-11 mh: Recalculate minimum maxs.
        method.maxStack = Math.max(method.maxStack + 2, 5);
    }
}
